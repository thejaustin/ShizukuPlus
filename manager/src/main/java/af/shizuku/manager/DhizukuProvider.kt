package af.shizuku.manager

import af.shizuku.manager.dhizuku.DhizukuCodeRules
import af.shizuku.manager.dhizuku.DhizukuCodeSessions
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.ServiceManager
import com.rosan.dhizuku.IDhizuku
import com.rosan.dhizuku.aidl.IDhizukuUserServiceConnection

class DhizukuProvider : ContentProvider() {
    private inner class DhizukuV1Binder : IDhizuku.Stub() {
        override fun getVersion(): Int = 1

        override fun getBinder(): IBinder? {
            // Dhizuku runs on Device Owner, so it doesn't need the Shizuku service (#680).
            if (!ShizukuSettings.isDhizukuModeEnabled()) return null

            val callingUid = Binder.getCallingUid()
            val myUid = android.os.Process.myUid()
            if (callingUid != myUid) {
                val pkgName = context?.packageManager?.getPackagesForUid(callingUid)?.firstOrNull() ?: ""
                if (!af.shizuku.manager.authorization.DhizukuGrants
                        .isGranted(pkgName, callingUid)
                ) {
                    return null
                }
            }

            return try {
                ServiceManager.getService(Context.DEVICE_POLICY_SERVICE)
            } catch (_: Exception) {
                null
            }
        }

        override fun isPermissionGranted(): Boolean {
            if (!ShizukuSettings.isDhizukuModeEnabled()) return false
            val callingUid = Binder.getCallingUid()
            if (callingUid == android.os.Process.myUid()) return true
            val pkgName = context?.packageManager?.getPackagesForUid(callingUid)?.firstOrNull() ?: ""
            return af.shizuku.manager.authorization.DhizukuGrants
                .isGranted(pkgName, callingUid)
        }

        override fun transact(
            code: Int,
            data: Bundle?,
        ): Bundle {
            val reply = Bundle()
            val adminComponent =
                android.content.ComponentName(
                    context?.packageName ?: "af.shizuku.plus",
                    af.shizuku.manager.admin.DhizukuAdminReceiver::class.java.name,
                )
            reply.putParcelable("component", adminComponent)
            reply.putParcelable("admin", adminComponent)
            reply.putParcelable("owner", adminComponent)
            return reply
        }
    }

    private inner class DhizukuV2Binder : Binder() {
        override fun getInterfaceDescriptor(): String = "com.rosan.dhizuku.aidl.IDhizuku"

        // Mirrors DhizukuV1Binder's authorization gate above - the caller must either be
        // this app itself or a package the user has explicitly granted via AuthorizationManager.
        private fun isCallerAuthorized(): Boolean {
            val callingUid = Binder.getCallingUid()
            if (callingUid == android.os.Process.myUid()) return true
            val pkgName = context?.packageManager?.getPackagesForUid(callingUid)?.firstOrNull() ?: ""
            return af.shizuku.manager.authorization.DhizukuGrants
                .isGranted(pkgName, callingUid)
        }

        private fun isRelayTargetAllowed(target: android.os.IBinder): Boolean {
            // A binder object living in this process (a local Binder) is one of ours.
            if (target is Binder) return false
            val descriptor =
                try {
                    target.interfaceDescriptor
                } catch (_: Exception) {
                    return false
                } ?: return true
            return OWN_DESCRIPTOR_PREFIXES.none { descriptor.startsWith(it) }
        }

        private fun enforceAnyInterface(
            data: android.os.Parcel,
            vararg descriptors: String,
        ): Boolean {
            for (descriptor in descriptors) {
                data.setDataPosition(0)
                try {
                    data.enforceInterface(descriptor)
                    return true
                } catch (_: SecurityException) {
                }
            }
            return false
        }

        private fun handleCodeCall(
            method: Int,
            data: android.os.Parcel,
            reply: android.os.Parcel?,
        ) {
            if (!isCallerAuthorized()) throw SecurityException("Not authorized for Dhizuku")
            val ctx = checkNotNull(context)
            val uid = Binder.getCallingUid()
            val pid = Binder.getCallingPid()
            val callerPackages = ctx.packageManager.getPackagesForUid(uid)

            // Unbinding stays possible without this: an app that lost the right only cleans up.
            fun requireCodeAccess() {
                val pkg = callerPackages?.firstOrNull().orEmpty()
                if (uid != android.os.Process.myUid() &&
                    !af.shizuku.manager.authorization.DhizukuGrants
                        .canRunCode(pkg, uid)
                ) {
                    throw SecurityException(
                        "Shizuku+ does not let $pkg run code. The user can allow it in Shizuku+: " +
                            ctx.getString(R.string.settings_dhizuku_code_apps),
                    )
                }
            }

            fun readComponent(): android.content.ComponentName {
                val bundle = if (data.readInt() != 0) Bundle.CREATOR.createFromParcel(data) else null
                bundle?.classLoader = android.content.ComponentName::class.java.classLoader

                @Suppress("DEPRECATION")
                val component =
                    requireNotNull(bundle?.getParcelable<android.content.ComponentName>("component")) {
                        "No user service component"
                    }
                if (!DhizukuCodeRules.isOwnPackage(component.packageName, callerPackages)) {
                    throw SecurityException("${component.packageName} does not belong to uid $uid")
                }
                return component
            }

            fun readConnection() = IDhizukuUserServiceConnection.Stub.asInterface(requireNotNull(data.readStrongBinder()))

            val identity = Binder.clearCallingIdentity()
            try {
                when (method) {
                    11 -> {
                        requireCodeAccess()
                        val command = data.createStringArray()
                        val environment = data.createStringArray()
                        val directory = data.readString()
                        DhizukuCodeRules.commandError(command)?.let { throw IllegalArgumentException(it) }
                        val process =
                            DhizukuCodeSessions.startProcess(
                                ctx,
                                uid,
                                clientBinders[uid to pid],
                                command!!.requireNoNulls(),
                                DhizukuCodeRules.parseEnvironment(environment),
                                directory,
                            )
                        reply?.writeNoException()
                        reply?.writeStrongBinder(process.asBinder())
                    }

                    12 -> {
                        requireCodeAccess()
                        val connection = readConnection()
                        DhizukuCodeSessions.bind(ctx, uid, pid, readComponent(), connection)
                        reply?.writeNoException()
                    }

                    13 -> {
                        DhizukuCodeSessions.unbind(uid, pid, readComponent())
                        reply?.writeNoException()
                    }

                    14 -> {
                        val connection = readConnection()
                        DhizukuCodeSessions.unbind(uid, readComponent(), connection)
                        reply?.writeNoException()
                    }
                }
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }

        override fun onTransact(
            code: Int,
            data: android.os.Parcel,
            reply: android.os.Parcel?,
            flags: Int,
        ): Boolean {
            if (!ShizukuSettings.isDhizukuModeEnabled()) return false

            if (code == FIRST_CALL_TRANSACTION + 10) { // TRANSACT_CODE_REMOTE_BINDER
                // Security gate first — only authorized callers may relay transactions.
                if (!isCallerAuthorized()) return false

                // Dhizuku.remoteTransact() writes the token with writeInterfaceToken(), which puts
                // header ints before the "com.rosan.dhizuku.server" string, so it has to be read
                // back with enforceInterface(). A plain readString() skip (84edaf5f) landed on the
                // header instead, so readStrongBinder() got nothing and every relayed call failed
                // (MDPC/OwnDroid route all their DevicePolicyManager calls through here, #670).
                if (!enforceAnyInterface(data, "com.rosan.dhizuku.server", "com.rosan.dhizuku.aidl.IDhizuku")) {
                    return false
                }
                val targetBinder = data.readStrongBinder() ?: return false
                // The target sees this app's uid, so it must never be Shizuku+'s own: the server
                // would take the call as coming from its manager and skip per-app scopes and
                // manager-only checks. Dhizuku clients relay system services.
                if (!isRelayTargetAllowed(targetBinder)) {
                    timber.log.Timber.w("Dhizuku relay to a Shizuku+ binder refused")
                    return false
                }
                val targetCode = data.readInt()
                val targetFlags = data.readInt()
                val targetData = android.os.Parcel.obtain()
                return try {
                    targetData.appendFrom(data, data.dataPosition(), data.dataAvail())
                    val identity = Binder.clearCallingIdentity()
                    try {
                        targetBinder.transact(targetCode, targetData, reply, targetFlags)
                    } finally {
                        Binder.restoreCallingIdentity(identity)
                    }
                } finally {
                    targetData.recycle()
                }
            }

            if (code >= FIRST_CALL_TRANSACTION + 0 && code <= FIRST_CALL_TRANSACTION + 4) {
                var isV2 = true
                try {
                    data.enforceInterface("com.rosan.dhizuku.aidl.IDhizuku")
                } catch (_: SecurityException) {
                    data.setDataPosition(0)
                    try {
                        data.enforceInterface("com.rosan.dhizuku.IDhizuku")
                        isV2 = false
                    } catch (_: SecurityException) {
                    }
                }
                when (code) {
                    FIRST_CALL_TRANSACTION + 0 -> { // getVersionCode (v2) / getVersion (v1)
                        reply?.writeNoException()
                        reply?.writeInt(if (isV2) 5 else 1)
                        return true
                    }
                    FIRST_CALL_TRANSACTION + 1 -> { // getVersionName (v2) / getBinder (v1)
                        reply?.writeNoException()
                        if (isV2) {
                            reply?.writeString("5.0")
                        } else {
                            val binder =
                                if (isCallerAuthorized()) {
                                    try {
                                        ServiceManager.getService(Context.DEVICE_POLICY_SERVICE)
                                    } catch (_: Exception) {
                                        null
                                    }
                                } else {
                                    null
                                }
                            reply?.writeStrongBinder(binder)
                        }
                        return true
                    }
                    FIRST_CALL_TRANSACTION + 2 -> { // isPermissionGranted
                        reply?.writeNoException()
                        reply?.writeInt(if (isCallerAuthorized()) 1 else 0)
                        return true
                    }
                    FIRST_CALL_TRANSACTION + 3 -> { // transact
                        reply?.writeNoException()
                        val adminComponent =
                            android.content.ComponentName(
                                context?.packageName ?: "af.shizuku.plus",
                                af.shizuku.manager.admin.DhizukuAdminReceiver::class.java.name,
                            )
                        val bundle = Bundle()
                        bundle.putParcelable("component", adminComponent)
                        bundle.putParcelable("admin", adminComponent)
                        bundle.putParcelable("owner", adminComponent)
                        reply?.writeBundle(bundle)
                        return true
                    }
                    FIRST_CALL_TRANSACTION + 4 -> { // getOwnerComponent
                        reply?.writeNoException()
                        val adminComponent =
                            android.content.ComponentName(
                                context?.packageName ?: "af.shizuku.plus",
                                af.shizuku.manager.admin.DhizukuAdminReceiver::class.java.name,
                            )
                        if (reply != null) {
                            reply.writeInt(1) // non-null Parcelable
                            adminComponent.writeToParcel(reply, 0)
                        }
                        return true
                    }
                }
            }

            // remoteProcess (11), bindUserService (12), unbindUserService (13) and
            // unbindUserServiceByConnection (14).
            if (code >= FIRST_CALL_TRANSACTION + 11 && code <= FIRST_CALL_TRANSACTION + 14) {
                if (!enforceAnyInterface(data, "com.rosan.dhizuku.aidl.IDhizuku")) return false
                try {
                    handleCodeCall(code - FIRST_CALL_TRANSACTION, data, reply)
                } catch (e: Exception) {
                    timber.log.Timber.w(e, "Dhizuku call %d failed", code - FIRST_CALL_TRANSACTION)
                    // Only these survive a parcel; anything else would reach the client as nothing.
                    reply?.setDataPosition(0)
                    reply?.writeException(
                        when (e) {
                            is SecurityException, is IllegalArgumentException, is IllegalStateException,
                            is UnsupportedOperationException,
                            -> e
                            else -> IllegalStateException(e.toString())
                        },
                    )
                }
                return true
            }

            // Lock task listeners (17, 18), bug reports and security logs (19-26) need a newer
            // server than the version reported above. Say so instead of sending an empty reply.
            if (code >= FIRST_CALL_TRANSACTION + 17 && code <= FIRST_CALL_TRANSACTION + 26) {
                if (!enforceAnyInterface(data, "com.rosan.dhizuku.aidl.IDhizuku")) return false
                reply?.writeException(
                    if (isCallerAuthorized()) {
                        UnsupportedOperationException("Shizuku+ does not support this Dhizuku call")
                    } else {
                        SecurityException("Not authorized for Dhizuku")
                    },
                )
                return true
            }

            // getDelegatedScopes (15) / setDelegatedScopes (16) from the v2 IDhizuku AIDL. Amarok
            // calls both right after it gets permission (#670). Like Dhizuku's own server, the
            // calls run as us (the device owner); unlike it, a client may only touch its own
            // package's scopes.
            if (code == FIRST_CALL_TRANSACTION + 15 || code == FIRST_CALL_TRANSACTION + 16) {
                try {
                    data.enforceInterface("com.rosan.dhizuku.aidl.IDhizuku")
                } catch (_: SecurityException) {
                    return false
                }
                val packageName = data.readString()
                val callingUid = Binder.getCallingUid()
                val callerPackages = context?.packageManager?.getPackagesForUid(callingUid).orEmpty()
                if (!isCallerAuthorized() ||
                    packageName == null ||
                    (callingUid != android.os.Process.myUid() && packageName !in callerPackages)
                ) {
                    reply?.writeException(SecurityException("Not authorized for Dhizuku scopes of $packageName"))
                    return true
                }
                val dpm = context?.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                val admin =
                    android.content.ComponentName(
                        context?.packageName ?: "af.shizuku.plus",
                        af.shizuku.manager.admin.DhizukuAdminReceiver::class.java.name,
                    )
                try {
                    if (dpm == null || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
                        throw UnsupportedOperationException("Delegated scopes need Android 8.0+")
                    }
                    if (code == FIRST_CALL_TRANSACTION + 15) {
                        val scopes = dpm.getDelegatedScopes(admin, packageName)
                        reply?.writeNoException()
                        reply?.writeStringArray(scopes.toTypedArray())
                    } else {
                        val scopes = data.createStringArray().orEmpty().toList()
                        dpm.setDelegatedScopes(admin, packageName, scopes)
                        reply?.writeNoException()
                    }
                } catch (e: Exception) {
                    reply?.writeException(e as? SecurityException ?: IllegalStateException(e.message))
                }
                return true
            }

            return super.onTransact(code, data, reply, flags)
        }
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun call(
        authority: String,
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle? = call(method, arg, extras)

    override fun call(
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle? {
        rememberClient(extras)
        val bundle = Bundle()
        val adminComponent =
            android.content.ComponentName(
                context?.packageName ?: "af.shizuku.plus",
                af.shizuku.manager.admin.DhizukuAdminReceiver::class.java.name,
            )
        bundle.putBinder("binder", DhizukuV1Binder())
        bundle.putBinder("dhizuku_binder", DhizukuV2Binder())
        bundle.putParcelable("component", adminComponent)
        bundle.putParcelable("admin", adminComponent)
        bundle.putParcelable("owner", adminComponent)
        bundle.putParcelable("dhizuku_component", adminComponent)
        return bundle
    }

    // Every client calls Dhizuku.init() (this provider) before requestPermission(), and only
    // here does Android tell us who is really calling. The permission activity is exported and
    // has nothing but the uid the request claims, so it only answers uids seen here: another app
    // can't raise an "Allow X?" prompt for an app that never asked. In memory is enough: clients
    // (Amarok, MDPC) call init() right before asking, and init() calls here again whenever this
    // process has died since.
    private fun rememberClient(extras: Bundle?) {
        val uid = Binder.getCallingUid()
        if (uid == android.os.Process.myUid()) return
        rememberClientBinder(uid, Binder.getCallingPid(), extras)
        val pm = context?.packageManager ?: return
        val isCompatAddOn =
            pm.getPackagesForUid(uid)?.contains(COMPAT_PACKAGE) == true &&
                runCatching { pm.checkSignatures(context!!.packageName, COMPAT_PACKAGE) }
                    .getOrDefault(android.content.pm.PackageManager.SIGNATURE_NO_MATCH) ==
                android.content.pm.PackageManager.SIGNATURE_MATCH
        if (isCompatAddOn) {
            val forwarded = runCatching { extras?.getInt(EXTRA_FORWARDED_CLIENT_UID, -1) }.getOrNull() ?: -1
            // The add-on from r3270/r3272 doesn't forward the uid. Its users would otherwise be
            // denied without a word, so while one is in use the check is skipped (the old
            // behavior) until they update it.
            if (forwarded >= 0) connectedUids.add(forwarded) else oldCompatAddOnSeen = true
            return
        }
        connectedUids.add(uid)
    }

    // Dhizuku-API sends a binder of its own with the call; its death ends that process's
    // remote processes. Not known for clients coming through the add-on.
    private fun rememberClientBinder(
        uid: Int,
        pid: Int,
        extras: Bundle?,
    ) {
        val client = runCatching { extras?.getBinder("client") }.getOrNull() ?: return
        val key = uid to pid
        runCatching {
            client.linkToDeath({ clientBinders.remove(key, client) }, 0)
            clientBinders[key] = client
        }
    }

    companion object {
        private val clientBinders = java.util.concurrent.ConcurrentHashMap<Pair<Int, Int>, IBinder>()

        private const val COMPAT_PACKAGE = "af.shizuku.plus.dhizuku"

        // Interface descriptors of the Shizuku+ server and its sub-binders (server, remote
        // process, Plus services, rish).
        private val OWN_DESCRIPTOR_PREFIXES = listOf("moe.shizuku.", "af.shizuku.", "rikka.shizuku.", "rikka.rish.")

        // Set by the Dhizuku Compat add-on (DhizukuProviderProxy); keep the two in sync.
        private const val EXTRA_FORWARDED_CLIENT_UID = "af.shizuku.plus.dhizuku.client_uid"

        private val connectedUids: MutableSet<Int> =
            java.util.concurrent.ConcurrentHashMap
                .newKeySet()

        @Volatile private var oldCompatAddOnSeen = false

        /** Whether [uid] has connected to this provider since the app process started. */
        fun hasConnected(uid: Int): Boolean = oldCompatAddOnSeen || uid in connectedUids
    }
}
