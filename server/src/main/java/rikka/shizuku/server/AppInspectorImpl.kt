package rikka.shizuku.server

import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.ServiceManager
import android.util.Log
import af.shizuku.server.IAppInspector
import af.shizuku.common.compat.Android17Compat
import af.shizuku.common.util.UserHandleCompat
import rikka.hidden.compat.ActivityManagerApis
import rikka.shizuku.server.api.IContentProviderUtils
import rikka.shizuku.server.util.InputValidationUtils
import rikka.shizuku.server.util.ShellExecutor
import java.io.File
import java.nio.file.Files

/** @param allowed whether the calling app may use this binder right now (see [RiskyBinderGate]). */
class AppInspectorImpl(private val allowed: java.util.function.BooleanSupplier) : IAppInspector.Stub() {

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        rikka.shizuku.server.util.RiskyBinderGate.enforce(code, allowed, "AppInspector")
        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        private const val TAG = "AppInspector"
        private const val LOGCAT_TIMESTAMP_LENGTH = 18 // "MM-DD HH:MM:SS.mmm"

        private fun activityManagerService(): Any? = try {
            val binder = ServiceManager.getService("activity") ?: return null
            Class.forName("android.app.IActivityManager\$Stub")
                .getDeclaredMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)
        } catch (_: Exception) { null }

        private fun callingUserId() = UserHandleCompat.getUserId(Binder.getCallingUid())
    }

    private fun pipeProcess(vararg args: String): ParcelFileDescriptor? = try {
        val (readSide, writeSide) = ParcelFileDescriptor.createPipe()
        Thread {
            try {
                // Nobody reads stderr; an undrained pipe past ~64KB would hang the child and the reader.
                val proc = ProcessBuilder(*args).start()
                rikka.shizuku.server.util.ShellExecutor.discard(proc.errorStream)
                try {
                    proc.inputStream.use { src ->
                        ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { dst ->
                            src.copyTo(dst)
                        }
                    }
                    proc.waitFor()
                } finally {
                    proc.destroy()
                }
            } catch (_: Exception) {
                try { writeSide.close() } catch (_: Exception) {}
            }
        }.also { it.isDaemon = true }.start()
        readSide
    } catch (_: Exception) { null }

    override fun backupViaSystemAgent(packageName: String?): ParcelFileDescriptor? {
        if (packageName.isNullOrBlank()) return null
        if (!InputValidationUtils.isValidPackageName(packageName)) return null
        // 'bu' is /system/bin/bu — the backup unit command used internally by 'adb backup'.
        // On Android ≤ 11, shell uid can call it without BACKUP permission because it was
        // designed for ADB (which already holds elevated trust). Android 12+ tightened this.
        // Output is a raw ADB backup stream: "ANDROID BACKUP" header + gzip-compressed tar.
        // As the contract says: from Android 12 the stream would come back without the app's data.
        if (android.os.Build.VERSION.SDK_INT >= 31) return null
        return pipeProcess("bu", "backup", "-noapk", packageName)
    }

    // android.os.RemoteCallback is hidden from the SDK.
    private fun remoteCallback(done: java.util.concurrent.CountDownLatch): Any {
        val listenerClass = Class.forName("android.os.RemoteCallback\$OnResultListener")
        val listener = java.lang.reflect.Proxy.newProxyInstance(
            listenerClass.classLoader, arrayOf(listenerClass)
        ) { proxy, method, args ->
            when (method.name) {
                "onResult" -> { done.countDown(); null }
                "equals" -> proxy === args?.get(0)
                "hashCode" -> System.identityHashCode(proxy)
                else -> "RemoteCallbackListener"
            }
        }
        return Class.forName("android.os.RemoteCallback").getConstructor(listenerClass).newInstance(listener)
    }

    override fun dumpHeap(pid: Int, destPath: String?): Boolean {
        if (pid <= 0 || destPath.isNullOrBlank()) return false
        if (!InputValidationUtils.isSafePath(destPath)) return false
        // Primary: IActivityManager.dumpHeap — passes a PFD instead of spawning am dumpheap
        try {
            val am = activityManagerService() ?: error("no activity service")
            val destFile = File(destPath)
            destFile.parentFile?.mkdirs()
            val pfd = ParcelFileDescriptor.open(
                destFile,
                ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE
            )
            pfd.use {
                // The dump is written asynchronously; the callback says when the file is complete.
                val done = java.util.concurrent.CountDownLatch(1)
                val callback = remoteCallback(done)
                val invoked = am.javaClass.methods.filter { it.name == "dumpHeap" }.any { m ->
                    runCatching {
                        // Param-count dispatch across API 26-35 variants:
                        // (String, int, boolean, String, PFD, RemoteCallback) — API 26-28
                        // (String, int, boolean, boolean, boolean, String, PFD, RemoteCallback) — API 29+
                        // (..., boolean, String dumpBitmaps, String path, PFD, RemoteCallback) — newest
                        when (m.parameterTypes.size) {
                            6 -> { m.invoke(am, pid.toString(), -1, true, destPath, pfd, callback); true }
                            8 -> { m.invoke(am, pid.toString(), -1, true, false, false, destPath, pfd, callback); true }
                            9 -> { m.invoke(am, pid.toString(), -1, true, false, false, null, destPath, pfd, callback); true }
                            else -> false
                        }
                    }.getOrDefault(false)
                }
                if (invoked) {
                    return done.await(60, java.util.concurrent.TimeUnit.SECONDS) && destFile.length() > 0
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "dumpHeap IPC failed for pid=$pid, falling back to exec", e)
        }
        // Fallback: am dumpheap (blocked on Samsung OneUI 8)
        return ShellExecutor.execBool("am", "dumpheap", pid.toString(), destPath)
    }

    override fun readLogcat(packageName: String?, maxLines: Int): String {
        val lines = maxLines.coerceIn(1, 10_000)
        return try {
            if (packageName.isNullOrBlank()) {
                // No filter: dump last N lines from the global log
                ShellExecutor.exec("logcat", "-d", "-t", lines.toString())
            } else {
                // Find PIDs for this package via 'ps', then filter logcat by pid
                val psOutput = ShellExecutor.exec("ps", "-A", "-o", "PID,NAME")
                val pids = psOutput.lines()
                    .drop(1) // skip "PID NAME" header
                    .filter { it.contains(packageName) }
                    .mapNotNull { it.trim().split("\\s+".toRegex()).firstOrNull()?.toIntOrNull() }

                if (pids.isEmpty()) {
                    // No running process — filter by package name substring in log lines
                    ShellExecutor.exec("logcat", "-d", "-t", lines.toString())
                        .lines()
                        .filter { it.contains(packageName) }
                        .takeLast(lines)
                        .joinToString("\n")
                } else {
                    // logcat takes one --pid per run: read each, then merge on the timestamp.
                    pids.flatMap { ShellExecutor.exec("logcat", "-d", "-t", lines.toString(), "--pid=$it").lines() }
                        .filter { it.isNotEmpty() && !it.startsWith("-----") }
                        .sortedBy { it.take(LOGCAT_TIMESTAMP_LENGTH) }
                        .takeLast(lines)
                        .joinToString("\n")
                }
            }
        } catch (_: Exception) { "" }
    }

    override fun getOpenFiles(pid: Int): List<String> {
        if (pid <= 0) return emptyList()
        // /proc/<pid>/fd/ contains one symlink per open fd pointing at the real path.
        // Shell can traverse this for any user process on all stock AOSP builds.
        val fdDir = File("/proc/$pid/fd")
        if (!fdDir.exists() || !fdDir.canRead()) return emptyList()
        return try {
            fdDir.listFiles()?.mapNotNull { fd ->
                try {
                    Files.readSymbolicLink(fd.toPath()).toString()
                        .takeIf { it.isNotBlank() && !it.startsWith("socket:") && !it.startsWith("anon_inode:") }
                } catch (_: Exception) { null }
            } ?: emptyList()
        } catch (_: Exception) { emptyList() }
    }

    override fun getExportedProviders(packageName: String?): List<String> {
        if (packageName.isNullOrBlank()) return emptyList()
        if (!InputValidationUtils.isValidPackageName(packageName)) return emptyList()
        // Primary: IPackageManager.getPackageInfo with GET_PROVIDERS — direct Binder IPC
        try {
            val pi = Android17Compat.getPackageInfo(
                packageName, PackageManager.GET_PROVIDERS.toLong(), callingUserId()
            )
            if (pi != null) {
                val authorities = mutableListOf<String>()
                pi.providers?.forEach { provider ->
                    if (provider.exported) {
                        // authority can be comma-separated (multi-authority provider)
                        provider.authority?.split(";")?.forEach { auth ->
                            val trimmed = auth.trim()
                            if (trimmed.isNotEmpty()) authorities.add(trimmed)
                        }
                    }
                }
                return authorities.distinct()
            }
        } catch (e: Exception) {
            Log.w(TAG, "getExportedProviders IPC failed for $packageName, falling back", e)
        }
        // Fallback: pm dump (may be blocked on Samsung SELinux)
        val output = ShellExecutor.exec("pm", "dump", packageName)
        val authorities = mutableListOf<String>()
        var pendingExported = false
        for (line in output.lines()) {
            val t = line.trim()
            when {
                t.startsWith("ContentProviderRecord") -> pendingExported = false
                t == "exported=true" -> pendingExported = true
                pendingExported && t.startsWith("authority=") -> {
                    val auth = t.removePrefix("authority=").trim()
                    if (auth.isNotEmpty()) authorities.add(auth)
                    pendingExported = false
                }
            }
        }
        return authorities.distinct()
    }

    override fun callContentProvider(uri: String?, method: String?, arg: String?): Bundle {
        val result = Bundle()
        if (uri == null || !ProviderUri.staysInUser(uri)) return result
        // Primary: direct IContentProvider.call() via Binder — no exec needed
        if (!method.isNullOrBlank()) {
            try {
                val authority = uri.removePrefix("content://").substringBefore("/").substringBefore("?")
                val provider = ActivityManagerApis.getContentProviderExternal(
                    authority, callingUserId(), null, "com.android.shell"
                )
                if (provider != null) {
                    return IContentProviderUtils.callCompat(
                        provider, "com.android.shell", authority, method, arg, null
                    ) ?: result
                }
            } catch (e: Exception) {
                Log.w(TAG, "callContentProvider IPC failed, falling back to exec", e)
            }
        }
        // Fallback: content call exec
        // --user: without it "content" talks to the owner's providers.
        val cmd = mutableListOf("content", "call", "--uri", uri, "--user", callingUserId().toString())
        if (!method.isNullOrBlank()) { cmd += listOf("--method", method) }
        if (!arg.isNullOrBlank()) { cmd += listOf("--arg", arg) }
        val output = ShellExecutor.exec(*cmd.toTypedArray())
        result.putString("raw", output)
        val inner = output.removePrefix("Bundle[{").removeSuffix("}]")
        for (pair in inner.split(", ")) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                result.putString(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim())
            }
        }
        return result
    }

    override fun queryContentProvider(uri: String?, projection: String?): List<Bundle> {
        if (uri == null || !ProviderUri.staysInUser(uri)) return emptyList()
        val cmd = mutableListOf("content", "query", "--uri", uri, "--user", callingUserId().toString())
        if (!projection.isNullOrBlank()) { cmd += listOf("--projection", projection) }
        val output = ShellExecutor.exec(*cmd.toTypedArray())
        // Each row: "Row: N col1=val1, col2=val2, ..."
        return output.lines()
            .filter { it.trimStart().startsWith("Row:") }
            .map { row ->
                val bundle = Bundle()
                val content = row.substringAfter("Row:").trimStart().substringAfter(" ")
                for (pair in content.split(", ")) {
                    val eq = pair.indexOf('=')
                    if (eq > 0) {
                        bundle.putString(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim())
                    }
                }
                bundle
            }
    }

    override fun getDumpsys(serviceName: String?): String {
        if (serviceName.isNullOrBlank()) return ""
        // Alphanumeric + underscore + dot only — no shell injection possible
        if (!serviceName.matches(Regex("[a-zA-Z0-9_.\\-]+"))) return ""
        return ShellExecutor.exec("dumpsys", serviceName)
    }

    override fun readProcFile(pid: Int, filename: String?): String {
        if (pid <= 0 || filename.isNullOrBlank()) return ""
        // Strict whitelist — we expose only files that are useful for inspection and
        // cannot be used for exploitation (no exe, environ, mem, etc.).
        val allowed = setOf(
            "maps", "status", "cmdline", "comm", "oom_score", "oom_adj",
            "smaps_rollup", "net/tcp", "net/tcp6", "net/unix", "net/udp6"
        )
        if (filename !in allowed) return ""
        return try {
            File("/proc/$pid/$filename").readText()
        } catch (_: Exception) { "" }
    }

    override fun getRunningAppPids(): Bundle {
        val bundle = Bundle()
        // Primary: IActivityManager.getRunningAppProcesses — no exec, works at shell UID
        try {
            val am = activityManagerService() ?: error("no activity service")
            val method = am.javaClass.methods.firstOrNull { it.name == "getRunningAppProcesses" }
                ?: error("getRunningAppProcesses not found")
            @Suppress("UNCHECKED_CAST")
            val procs = method.invoke(am) as? List<*>
            if (!procs.isNullOrEmpty()) {
                procs.forEach { p ->
                    if (p == null) return@forEach
                    try {
                        val name = p.javaClass.getField("processName").get(p) as? String ?: return@forEach
                        val pid = p.javaClass.getField("pid").get(p) as? Int ?: return@forEach
                        if (name.contains('.') && !name.startsWith('/')) bundle.putInt(name, pid)
                    } catch (_: Exception) {}
                }
                return bundle
            }
        } catch (e: Exception) {
            Log.w(TAG, "getRunningAppPids IPC failed, falling back to exec", e)
        }
        // Fallback: ps -A (may be blocked on Samsung SELinux)
        try {
            val output = ShellExecutor.exec("ps", "-A", "-o", "PID,NAME")
            for (line in output.lines().drop(1)) {
                val parts = line.trim().split("\\s+".toRegex(), 2)
                val pid = parts.getOrNull(0)?.toIntOrNull() ?: continue
                val name = parts.getOrNull(1) ?: continue
                if (name.contains('.') && !name.startsWith('/')) bundle.putInt(name, pid)
            }
        } catch (_: Exception) {}
        return bundle
    }
}
