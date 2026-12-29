package rikka.shizuku.server

import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import af.shizuku.server.IOverlayManagerPlus
import af.shizuku.common.util.UserHandleCompat
import rikka.shizuku.server.overlay.OverlayEntry
import rikka.shizuku.server.overlay.ResourceOverlayEngine
import rikka.shizuku.server.overlay.SystemOverlayBackend
import rikka.shizuku.server.util.OsUtils
import rikka.shizuku.server.util.InputValidationUtils
import rikka.shizuku.server.util.ShellExecutor

/**
 * Overlay Bridge implementation — provides [IOverlayManagerPlus] to Hex Installer
 * (com.samsung.android.hexinstall) and other theming engines on Samsung OneUI 8 / Android 16.
 *
 * Design: dual-path per method.
 *   Primary   — reflection into IOverlayManager with version-aware signature probing.
 *   Fallback  — `cmd overlay <action>` via Runtime.exec(), which works on all API levels
 *               and is what Shizuku's shell-uid context already uses for other operations.
 *
 * API change timeline (tested/known):
 *   API ≤ 30  : setEnabled(String, boolean, int)
 *   API 31+   : setEnabled() gone; use OverlayManagerTransaction + commit()
 *   Samsung OneUI 8 (API 36 base): Samsung-extended OverlayManager — reflection is unreliable;
 *               `cmd overlay` remains the authoritative path.
 *
 * One UI 7+ theme activation:
 *   On API 35+ Samsung devices, enabling a themed overlay triggers Samsung's setup wizard
 *   unless `settings/system/current_sec_active_themepackage` already names an active theme.
 *   setOverlayEnabled() auto-writes this setting after a successful enable on those devices
 *   (discovered by community contributor Bingblop, issue #533). The explicit
 *   setActiveThemePackage() method lets callers write it independently with any package name.
 */
class OverlayManagerPlusImpl(private val allowed: java.util.function.BooleanSupplier) : IOverlayManagerPlus.Stub() {

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        rikka.shizuku.server.util.RiskyBinderGate.enforce(code, allowed, "OverlayManagerPlus")
        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        private const val TAG = "OverlayManagerPlus"
        private const val OVERLAY_SERVICE = "overlay"
        private val RESOURCE_NAME = Regex("[A-Za-z0-9_.]+:[a-z]+/[A-Za-z0-9_.]+")

        /** True on Samsung devices running One UI 7+ (Android 15 / API 35+). */
        private fun isSamsungOneUI7Plus(): Boolean =
            Build.MANUFACTURER.equals("samsung", ignoreCase = true) &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

        /**
         * Resolve a UID to its primary package name via IPackageManager reflection.
         * Returns null if the lookup fails — callers should be defensive.
         */
        private fun getPackageNameForUid(uid: Int): String? {
            return try {
                val pmBinder = ServiceManager.getService("package") ?: return null
                val stub = Class.forName("android.content.pm.IPackageManager\$Stub")
                val pm = stub.getMethod("asInterface", IBinder::class.java).invoke(null, pmBinder)
                @Suppress("UNCHECKED_CAST")
                val pkgs = pm.javaClass
                    .getMethod("getPackagesForUid", Int::class.java)
                    .invoke(pm, uid) as? Array<String>
                pkgs?.firstOrNull()
            } catch (e: Exception) {
                Log.w(TAG, "getPackageNameForUid($uid): ${e.message}")
                null
            }
        }
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private fun getService(): IBinder? = ServiceManager.getService(OVERLAY_SERVICE)

    /** Obtain an IOverlayManager proxy via reflection, or null if unavailable. */
    private fun getIOverlayManager(): Any? {
        return try {
            val binder = getService() ?: return null
            val stub = Class.forName("android.content.om.IOverlayManager\$Stub")
            val asInterface = stub.getMethod("asInterface", IBinder::class.java)
            asInterface.invoke(null, binder)
        } catch (e: Exception) {
            Log.w(TAG, "getIOverlayManager: reflection unavailable — ${e.message}")
            null
        }
    }

    /**
     * Run a `cmd overlay` subcommand and return true on exit-code 0.
     * Example: runOverlayCmd("enable", "--user", "0", packageName)
     */
    private fun runOverlayCmd(vararg args: String): Boolean {
        val cmd = arrayOf("cmd", "overlay", *args)
        Log.d(TAG, "runOverlayCmd: ${cmd.joinToString(" ")}")
        val ok = ShellExecutor.execBool(*cmd)
        if (!ok) Log.w(TAG, "runOverlayCmd failed: ${args.joinToString(" ")}")
        return ok
    }

    /**
     * Capture stdout from a `cmd overlay` subcommand, or null on failure.
     */
    private fun runOverlayCmdOutput(vararg args: String): String? {
        val cmd = arrayOf("cmd", "overlay", *args)
        Log.d(TAG, "runOverlayCmdOutput: ${cmd.joinToString(" ")}")
        val out = ShellExecutor.exec(*cmd)
        return out.ifEmpty { null }
    }

    // -------------------------------------------------------------------------
    // setOverlayEnabled
    // -------------------------------------------------------------------------

    override fun setOverlayEnabled(packageName: String?, enabled: Boolean): Boolean {
        if (packageName == null) return false
        // Derive user from the caller's UID, not the server's own UID (which is always shell/root
        // and always maps to user 0 — incorrect for multi-user setups).
        val callingUid = Binder.getCallingUid()
        val userId = UserHandleCompat.getUserId(callingUid)
        Log.d(TAG, "setOverlayEnabled pkg=$packageName enabled=$enabled userId=$userId")

        val service = getIOverlayManager()
        var succeeded = false

        // --- Primary path: IOverlayManager.setEnabled(String, boolean, int) ---
        // This method exists in the AIDL on ALL API levels (including 31+); the previous
        // implementation incorrectly skipped it for API 31+ and used a transaction-builder
        // path whose setEnabled() method doesn't actually exist on the builder class.
        if (!succeeded && service != null) {
            try {
                val method = service.javaClass.getMethod(
                    "setEnabled", String::class.java, Boolean::class.java, Int::class.java
                )
                // False is a refusal, not an exception.
                succeeded = method.invoke(service, packageName, enabled, userId) != false
            } catch (e: Exception) {
                Log.w(TAG, "setOverlayEnabled: setEnabled() reflection failed — ${e.message}")
            }
        }

        // --- Secondary path: Samsung-specific setEnabledExclusive (OneUI font/theme overlays) ---
        // Samsung's IOverlayManager adds setEnabledExclusive and setEnabledExclusiveInCategory
        // for themed overlays where only one overlay per target resource should be active.
        if (!succeeded && service != null && enabled) {
            try {
                val method = service.javaClass.getMethod(
                    "setEnabledExclusive", String::class.java, Boolean::class.java, Int::class.java
                )
                method.invoke(service, packageName, true, userId)
                Log.i(TAG, "setOverlayEnabled: setEnabledExclusive() reflection succeeded")
                succeeded = true
            } catch (_: Exception) {}

            if (!succeeded) {
                try {
                    val method = service.javaClass.getMethod(
                        "setEnabledExclusiveInCategory", String::class.java, Int::class.java
                    )
                    method.invoke(service, packageName, userId)
                    Log.i(TAG, "setOverlayEnabled: setEnabledExclusiveInCategory() reflection succeeded")
                    succeeded = true
                } catch (_: Exception) {}
            }
        }

        // --- Tertiary path: OverlayManagerTransaction (API 31+, AOSP OMT commit) ---
        if (!succeeded && service != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val txBuilderClass = Class.forName("android.content.om.OverlayManagerTransaction\$Builder")
                val txBuilder = txBuilderClass.getConstructor().newInstance()
                // On some AOSP builds, the transaction builder has setEnabled/setEnabledExclusive
                for (methodName in listOf("setEnabled", "setEnabledExclusive")) {
                    if (succeeded) break
                    try {
                        val m = txBuilderClass.getMethod(
                            methodName, String::class.java, Boolean::class.java, Int::class.java
                        )
                        m.invoke(txBuilder, packageName, enabled, userId)
                        val tx = txBuilderClass.getMethod("build").invoke(txBuilder)
                        val txClass = Class.forName("android.content.om.OverlayManagerTransaction")
                        service.javaClass.getMethod("commit", txClass).invoke(service, tx)
                        Log.i(TAG, "setOverlayEnabled: OMT.$methodName() succeeded")
                        succeeded = true
                    } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                Log.w(TAG, "setOverlayEnabled: OverlayManagerTransaction path failed — ${e.message}")
            }
        }

        // --- Fallback path: cmd overlay ---
        if (!succeeded) {
            val action = if (enabled) "enable" else "disable"
            succeeded = runOverlayCmd(action, "--user", userId.toString(), packageName)
            if (succeeded) Log.i(TAG, "setOverlayEnabled: cmd overlay fallback succeeded")
            else Log.e(TAG, "setOverlayEnabled: all paths failed for $packageName")
        }

        // On Samsung One UI 7+, bypass the mandatory theme setup wizard by writing
        // current_sec_active_themepackage right after a successful enable. Use the caller's
        // package name when available (Hex Installer), falling back to the overlay package.
        // Only when no theme is recorded: this used to replace the user's real theme entry.
        if (succeeded && enabled && isSamsungOneUI7Plus() &&
            ShellExecutor.exec("settings", "get", "system", "current_sec_active_themepackage").let { it.isEmpty() || it == "null" }
        ) {
            val callerPkg = getPackageNameForUid(callingUid) ?: packageName
            Log.d(TAG, "setOverlayEnabled: auto-setting active theme package → $callerPkg")
            setActiveThemePackage(callerPkg)
        }

        return succeeded
    }

    // -------------------------------------------------------------------------
    // setHighestPriority
    // -------------------------------------------------------------------------

    override fun setHighestPriority(packageName: String?): Boolean {
        if (packageName == null) return false
        val userId = UserHandleCompat.getUserId(Binder.getCallingUid())
        Log.d(TAG, "setHighestPriority pkg=$packageName userId=$userId")

        // --- Primary path: reflection ---
        try {
            val service = getIOverlayManager()
            if (service != null) {
                // Try the classic 2-arg signature first (API ≤ 30)
                val method = try {
                    service.javaClass.getMethod("setHighestPriority", String::class.java, Int::class.java)
                } catch (_: NoSuchMethodException) {
                    // API 31+ may have removed this; log and fall through
                    Log.w(TAG, "setHighestPriority: 2-arg method not found on API ${Build.VERSION.SDK_INT}")
                    null
                }
                if (method != null) {
                    if (method.invoke(service, packageName, userId) != false) return true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "setHighestPriority: reflection failed — ${e.message}")
        }

        // --- Fallback path: cmd overlay ---
        val ok = runOverlayCmd("set-priority", "--user", userId.toString(), packageName, "highest")
        if (ok) Log.i(TAG, "setHighestPriority: cmd overlay fallback succeeded")
        else Log.e(TAG, "setHighestPriority: both reflection and cmd overlay failed for $packageName")
        return ok
    }

    // -------------------------------------------------------------------------
    // getAllOverlays
    // -------------------------------------------------------------------------

    override fun getAllOverlays(): List<String> {
        val userId = UserHandleCompat.getUserId(Binder.getCallingUid())
        Log.d(TAG, "getAllOverlays userId=$userId")

        // --- Primary path: reflection ---
        try {
            val service = getIOverlayManager()
            if (service != null) {
                val method = try {
                    service.javaClass.getMethod("getAllOverlays", Int::class.java)
                } catch (_: NoSuchMethodException) { null }

                if (method != null) {
                    @Suppress("UNCHECKED_CAST")
                    val result = method.invoke(service, userId) as? Map<*, *>
                    if (result != null) {
                        val list = mutableListOf<String>()
                        result.values.forEach { overlayList ->
                            (overlayList as? List<*>)?.forEach { info ->
                                if (info == null) return@forEach
                                val pkgName = extractOverlayPackageName(info)
                                val isEnabled = extractOverlayEnabled(info)
                                if (pkgName != null) {
                                    list.add("$pkgName:$isEnabled")
                                }
                            }
                        }
                        Log.i(TAG, "getAllOverlays: reflection succeeded, found ${list.size} overlays")
                        return list
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "getAllOverlays: reflection failed — ${e.message}")
        }

        // --- Fallback path: cmd overlay list ---
        return parseOverlayListOutput(userId)
    }

    /**
     * Extract the package name from an OverlayInfo instance using multiple fallback strategies,
     * because the field/method name differs across Android versions:
     *   - API ≤ 29: getPackageName() method
     *   - API 30+:  overlayPackageName field (public)
     *   - Samsung:  packageName field
     */
    private fun extractOverlayPackageName(info: Any): String? {
        // 1. getPackageName() method (AOSP ≤ 29)
        try {
            return info.javaClass.getMethod("getPackageName").invoke(info) as? String
        } catch (_: Exception) {}

        // 2. overlayPackageName field (AOSP 30+)
        try {
            val f = info.javaClass.getField("overlayPackageName")
            f.isAccessible = true
            return f.get(info) as? String
        } catch (_: Exception) {}

        // 3. packageName field (Samsung OEM customizations)
        try {
            val f = info.javaClass.getDeclaredField("packageName")
            f.isAccessible = true
            return f.get(info) as? String
        } catch (_: Exception) {}

        // 4. mPackageName field (internal naming convention)
        try {
            val f = info.javaClass.getDeclaredField("mPackageName")
            f.isAccessible = true
            return f.get(info) as? String
        } catch (_: Exception) {}

        Log.w(TAG, "extractOverlayPackageName: could not extract package name from ${info.javaClass.name}")
        return null
    }

    /**
     * Extract the enabled state from an OverlayInfo instance, returning false on any failure.
     */
    private fun extractOverlayEnabled(info: Any): Boolean {
        // 1. isEnabled() method
        try {
            return info.javaClass.getMethod("isEnabled").invoke(info) as? Boolean ?: false
        } catch (_: Exception) {}

        // 2. state field (int; STATE_ENABLED = 3 in AOSP)
        try {
            val f = info.javaClass.getDeclaredField("state")
            f.isAccessible = true
            val state = f.get(info) as? Int ?: return false
            return state == 3 // STATE_ENABLED
        } catch (_: Exception) {}

        // 3. isEnabled field (boolean)
        try {
            val f = info.javaClass.getDeclaredField("isEnabled")
            f.isAccessible = true
            return f.get(info) as? Boolean ?: false
        } catch (_: Exception) {}

        return false
    }

    /**
     * Parse the text output of `cmd overlay list --user <userId>` into the same
     * "packageName:enabled" format that the reflection path produces.
     *
     * Output format (AOSP):
     *   com.android.target
     *     [x] com.android.overlay (enabled)
     *     [ ] com.other.overlay (disabled)
     */
    private fun parseOverlayListOutput(userId: Int): List<String> {
        val output = runOverlayCmdOutput("list", "--user", userId.toString())
            ?: return emptyList()
        val list = mutableListOf<String>()
        for (line in output.lines()) {
            val trimmed = line.trim()
            // Lines that describe an overlay start with "[x]" (enabled) or "[ ]" (disabled)
            if (trimmed.startsWith("[")) {
                val enabled = trimmed.startsWith("[x]")
                // Package name follows the bracket+space marker, e.g. "[x] com.foo.overlay"
                val pkg = trimmed.substringAfter("] ").substringBefore(" ").trim()
                if (pkg.isNotEmpty() && pkg.contains(".")) {
                    list.add("$pkg:$enabled")
                }
            }
        }
        Log.i(TAG, "getAllOverlays: cmd overlay fallback found ${list.size} overlays")
        return list
    }

    // -------------------------------------------------------------------------
    // injectResourceOverlay
    // -------------------------------------------------------------------------

    // Resources, by name, on Android 12+ with a root server. See ResourceOverlayEngine for the rules.
    private val resourceOverlays by lazy {
        ResourceOverlayEngine(SystemOverlayBackend(), { OsUtils.getUid() == 0 })
    }

    private fun callingUserId() = UserHandleCompat.getUserId(Binder.getCallingUid())

    private fun callingPackage(): String =
        getPackageNameForUid(Binder.getCallingUid()) ?: throw SecurityException("unknown caller")

    private fun requireResourceOverlays() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            throw UnsupportedOperationException("resource overlays need Android 12 or newer")
        }
    }

    /** Older one-resource call: false on any failure. Calling it again for a resource replaces the value. */
    override fun injectResourceOverlay(
        targetPackage: String?,
        resourceName: String?,
        type: Int,
        value: String?
    ): Boolean {
        if (targetPackage == null || resourceName == null || value == null) return false
        return try {
            requireResourceOverlays()
            resourceOverlays.set(
                callingPackage(),
                ResourceOverlayEngine.nameFor(targetPackage, resourceName),
                targetPackage,
                listOf(OverlayEntry(resourceName, type, value)),
                callingUserId(),
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "injectResourceOverlay $targetPackage/$resourceName: ${e.message}")
            false
        }
    }

    override fun setResourceOverlay(
        name: String?,
        targetPackage: String?,
        resourceNames: Array<String>?,
        types: IntArray?,
        values: Array<String>?
    ): Boolean {
        requireResourceOverlays()
        require(name != null && targetPackage != null && resourceNames != null && types != null && values != null) {
            "missing argument"
        }
        require(resourceNames.size == types.size && types.size == values.size) {
            "resourceNames, types and values must have the same length"
        }
        val entries = resourceNames.indices.map { OverlayEntry(resourceNames[it], types[it], values[it]) }
        resourceOverlays.set(callingPackage(), name, targetPackage, entries, callingUserId())
        return true
    }

    override fun setResourceOverlayEnabled(name: String?, enabled: Boolean): Boolean {
        requireResourceOverlays()
        requireNotNull(name) { "missing name" }
        return resourceOverlays.setEnabled(callingPackage(), name, enabled, callingUserId())
    }

    override fun removeResourceOverlay(name: String?): Boolean {
        requireResourceOverlays()
        requireNotNull(name) { "missing name" }
        return resourceOverlays.remove(callingPackage(), name, callingUserId())
    }

    override fun getResourceOverlays(): List<String> {
        requireResourceOverlays()
        return resourceOverlays.list(callingPackage(), callingUserId())
    }

    // -------------------------------------------------------------------------
    // prepareShadowMount
    // -------------------------------------------------------------------------

    override fun prepareShadowMount(callingPackage: String?, partition: String?): Boolean {
        if (callingPackage == null || partition == null) return false
        Log.i(TAG, "Ghost Bridge: Preparing shadow mount for partition=$partition requested by $callingPackage")
        // Mounting an OverlayFS needs root and isn't built; saying otherwise misled callers.
        return false
    }

    // -------------------------------------------------------------------------
    // setActiveThemePackage (Samsung One UI 7+)
    // -------------------------------------------------------------------------

    override fun setActiveThemePackage(packageName: String?): Boolean {
        if (!isSamsungOneUI7Plus()) {
            Log.d(TAG, "setActiveThemePackage: skipping (not Samsung One UI 7+)")
            return true // not an error — simply a no-op on non-Samsung devices
        }

        val cmd = if (packageName.isNullOrEmpty()) {
            Log.d(TAG, "setActiveThemePackage: clearing current_sec_active_themepackage")
            arrayOf("settings", "delete", "system", "current_sec_active_themepackage")
        } else {
            Log.d(TAG, "setActiveThemePackage: setting current_sec_active_themepackage=$packageName")
            arrayOf("settings", "put", "system", "current_sec_active_themepackage", packageName)
        }

        val ok = ShellExecutor.execBool(*cmd)
        if (ok) {
            Log.i(TAG, "setActiveThemePackage: succeeded for ${packageName ?: "(cleared)"}")
        } else {
            Log.e(TAG, "setActiveThemePackage: failed for ${packageName ?: "(cleared)"}")
        }
        return ok
    }

    override fun lookupResource(packageName: String?, resourceName: String?): String? {
        if (packageName == null || !InputValidationUtils.isValidPackageName(packageName)) return null
        if (resourceName == null || !RESOURCE_NAME.matches(resourceName)) return null
        val userId = UserHandleCompat.getUserId(Binder.getCallingUid()).toString()
        return ShellExecutor.exec("cmd", "overlay", "lookup", "--user", userId, packageName, resourceName).ifEmpty { null }
    }
}
