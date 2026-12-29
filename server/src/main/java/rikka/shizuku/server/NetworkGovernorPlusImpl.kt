package rikka.shizuku.server

import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import af.shizuku.server.INetworkGovernorPlus
import rikka.hidden.compat.ActivityManagerApis
import af.shizuku.common.compat.Android17Compat
import rikka.shizuku.server.api.IContentProviderUtils
import rikka.shizuku.server.util.InputValidationUtils
import af.shizuku.common.util.UserHandleCompat

/** @param allowed whether the calling app may use this binder right now (see [RiskyBinderGate]). */
class NetworkGovernorPlusImpl(private val allowed: java.util.function.BooleanSupplier) : INetworkGovernorPlus.Stub() {

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        rikka.shizuku.server.util.RiskyBinderGate.enforce(code, allowed, "NetworkGovernorPlus")
        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        private const val TAG = "NetworkGovernorPlus"
        // NetworkPolicyManager.POLICY_REJECT_METERED_BACKGROUND. Bit 4 is the opposite
        // (ALLOW_METERED_BACKGROUND, the user's "unrestricted data" switch), so it is left alone.
        private const val POLICY_REJECT_METERED_BACKGROUND = 1

        internal fun isRestrictedPolicy(policy: Int) = policy and POLICY_REJECT_METERED_BACKGROUND != 0
    }

    override fun setPrivateDns(mode: String?, hostname: String?): Boolean {
        // mode: "off", "opportunistic", "hostname"
        
        // Validate DNS mode parameter
        if (mode != null && !InputValidationUtils.isValidDnsMode(mode)) {
            throw IllegalArgumentException(
                "Invalid DNS mode: $mode. Valid modes are: off, opportunistic, hostname"
            )
        }
        
        // Validate and sanitize DNS hostname parameter
        val sanitizedHostname = if (hostname != null) {
            InputValidationUtils.validateAndSanitizeHostname(hostname).also { sanitized ->
                if (sanitized == null) {
                    throw IllegalArgumentException(
                        "Invalid DNS hostname: $hostname. Must be a valid hostname format"
                    )
                }
            }
        } else null
        
        val userId = UserHandleCompat.getUserId(Binder.getCallingUid())
        try {
            val provider = ActivityManagerApis.getContentProviderExternal("settings", userId, null, "com.android.shell")
            if (provider != null) {
                if (mode != null) {
                    val extras = Bundle().apply { putString("value", mode); putInt("_user", userId) }
                    IContentProviderUtils.callCompat(provider, null, "settings", "PUT_global", "private_dns_mode", extras)
                }
                if (sanitizedHostname != null) {
                    val extras = Bundle().apply { putString("value", sanitizedHostname); putInt("_user", userId) }
                    IContentProviderUtils.callCompat(provider, null, "settings", "PUT_global", "private_dns_specifier", extras)
                }
                return true
            }
        } catch (e: Exception) {
            Log.e(TAG, "setPrivateDns failed", e)
        }
        return false
    }

    override fun restrictAppNetwork(packageName: String?, restricted: Boolean): Boolean {
        if (packageName == null) return false
        val binder = ServiceManager.getService("netpolicy") ?: return false
        return try {
            val stub = Class.forName("android.net.INetworkPolicyManager\$Stub")
            val asInterface = stub.getMethod("asInterface", IBinder::class.java)
            val service = asInterface.invoke(null, binder) ?: return false

            val userId = UserHandleCompat.getUserId(Binder.getCallingUid())
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, userId)
                ?: return false
            val uid = ai.uid

            // add/remove rather than set, so the other policy bits of this uid survive.
            val name = if (restricted) "addUidPolicy" else "removeUidPolicy"
            val method = service.javaClass.getMethod(name, Int::class.java, Int::class.java)
            method.invoke(service, uid, POLICY_REJECT_METERED_BACKGROUND)
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun isAppNetworkRestricted(packageName: String?): Boolean {
        if (packageName == null) return false
        val binder = ServiceManager.getService("netpolicy") ?: return false
        return try {
            val stub = Class.forName("android.net.INetworkPolicyManager\$Stub")
            val asInterface = stub.getMethod("asInterface", IBinder::class.java)
            val service = asInterface.invoke(null, binder) ?: return false

            val userId = UserHandleCompat.getUserId(Binder.getCallingUid())
            val ai = Android17Compat.getApplicationInfo(packageName, 0L, userId)
                ?: return false
            val uid = ai.uid

            val method = service.javaClass.getMethod("getUidPolicy", Int::class.java)
            isRestrictedPolicy(method.invoke(service, uid) as Int)
        } catch (_: Exception) {
            false
        }
    }
}
