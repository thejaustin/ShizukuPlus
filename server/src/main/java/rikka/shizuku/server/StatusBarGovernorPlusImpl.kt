package rikka.shizuku.server

import android.content.ComponentName
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import af.shizuku.server.IStatusBarGovernorPlus
import af.shizuku.common.util.UserHandleCompat
import rikka.hidden.compat.ActivityManagerApis
import rikka.shizuku.server.api.IContentProviderUtils
import rikka.shizuku.server.util.ShellExecutor

/** @param allowed whether the calling app may use this binder right now (see [RiskyBinderGate]). */
class StatusBarGovernorPlusImpl(private val allowed: java.util.function.BooleanSupplier) : IStatusBarGovernorPlus.Stub() {

    override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
        rikka.shizuku.server.util.RiskyBinderGate.enforce(code, allowed, "StatusBarGovernorPlus")
        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        private const val TAG = "StatusBarGovernorPlus"
        private const val DISABLE_EXPAND = 0x10000 // StatusBarManager.DISABLE_EXPAND
        private const val TILES_KEY = "sysui_qs_tiles"

        private fun statusBarService(): Any? = try {
            val binder = ServiceManager.getService("statusbar") ?: return null
            Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
                .getDeclaredMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)
        } catch (e: Exception) {
            Log.w(TAG, "IStatusBarService unavailable", e)
            null
        }
    }

    private fun callingUserId() = UserHandleCompat.getUserId(Binder.getCallingUid())

    private fun putSecureSetting(key: String, value: String): Boolean {
        return try {
            val userId = callingUserId()
            val provider = ActivityManagerApis.getContentProviderExternal(
                "settings", userId, null, "com.android.shell"
            ) ?: return false
            // Without _user the provider goes by the server, which is always the main user.
            val extras = Bundle().apply { putString("value", value); putInt("_user", userId) }
            IContentProviderUtils.callCompat(provider, null, "settings", "PUT_secure", key, extras)
            true
        } catch (e: Exception) {
            Log.w(TAG, "putSecureSetting $key failed", e)
            false
        }
    }

    private fun getSecureSetting(key: String): String {
        return try {
            val userId = callingUserId()
            val provider = ActivityManagerApis.getContentProviderExternal(
                "settings", userId, null, "com.android.shell"
            ) ?: return ""
            val result = IContentProviderUtils.callCompat(
                provider, null, "settings", "GET_secure", key, Bundle().apply { putInt("_user", userId) }
            )
            result?.getString("value") ?: ""
        } catch (e: Exception) {
            Log.w(TAG, "getSecureSetting $key failed", e)
            ""
        }
    }

    // Android undoes a disable when the process owning its token dies, and needs the same token to
    // undo it earlier. This one lives as long as the server; setExpansionDisabled takes the app's.
    private val serverToken = Binder()

    private fun disable(what: Int, token: IBinder): Boolean =
        try {
            val sb = statusBarService() ?: error("no statusbar service")
            sb.javaClass
                .getMethod("disable", Int::class.java, IBinder::class.java, String::class.java)
                .invoke(sb, what, token, "com.android.shell")
            true
        } catch (e: Exception) {
            Log.w(TAG, "disable($what) failed", e)
            false
        }

    override fun disableExpansion(): Boolean =
        disable(DISABLE_EXPAND, serverToken) || ShellExecutor.execBool("cmd", "statusbar", "send-disable-flag", "statusbar-expansion")

    override fun enableExpansion(): Boolean = disable(0, serverToken) || ShellExecutor.execBool("cmd", "statusbar", "send-disable-flag", "none")

    override fun setExpansionDisabled(disabled: Boolean, token: IBinder?): Boolean =
        token != null && disable(if (disabled) DISABLE_EXPAND else 0, token)

    override fun expandNotifications(): Boolean {
        try {
            val sb = statusBarService() ?: error("no statusbar service")
            sb.javaClass.getMethod("expandNotificationsPanel").invoke(sb)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "expandNotifications IPC failed, falling back to exec", e)
        }
        return ShellExecutor.execBool("cmd", "statusbar", "expand-notifications")
    }

    override fun clickTile(component: String?): Boolean {
        if (component.isNullOrBlank()) return false
        // Primary: IStatusBarService.clickTile(ComponentName) — direct Binder IPC
        try {
            val sb = statusBarService() ?: error("no statusbar service")
            val cn = ComponentName.unflattenFromString(component)
                ?: error("invalid ComponentName: $component")
            val method = sb.javaClass.methods.firstOrNull { it.name == "clickTile" }
                ?: error("clickTile not found")
            method.invoke(sb, cn)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "clickTile IPC failed for $component, falling back to exec", e)
        }
        return ShellExecutor.execBool("cmd", "statusbar", "click-tile", component)
    }

    override fun getCurrentTiles(): String {
        // Primary: secure settings ContentProvider GET — no exec needed
        val result = getSecureSetting(TILES_KEY)
        if (result.isNotEmpty()) return result
        // Fallback: settings get exec
        return ShellExecutor.exec("settings", "get", "secure", TILES_KEY).takeIf { it != "null" }.orEmpty()
    }

    override fun setTiles(tileList: String?): Boolean {
        if (tileList.isNullOrBlank()) return false
        // System UI itself first: One UI puts its own list back when only the setting changes.
        if (Build.VERSION.SDK_INT >= 33 && ShellExecutor.execBool("cmd", "statusbar", "set-tiles", tileList)) return true
        return putSecureSetting(TILES_KEY, tileList)
    }

    override fun collapse(): Boolean {
        // Primary: IStatusBarService.collapsePanels() — direct Binder IPC
        try {
            val sb = statusBarService() ?: error("no statusbar service")
            val method = sb.javaClass.methods.firstOrNull { it.name == "collapsePanels" }
                ?: error("collapsePanels not found")
            method.invoke(sb)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "collapse IPC failed, falling back to exec", e)
        }
        return ShellExecutor.execBool("cmd", "statusbar", "collapse")
    }

    override fun expandSettings(): Boolean {
        // Primary: IStatusBarService.expandSettingsPanel — direct Binder IPC
        try {
            val sb = statusBarService() ?: error("no statusbar service")
            sb.javaClass.getMethod("expandSettingsPanel", String::class.java).invoke(sb, null as String?)
            return true
        } catch (e: Exception) {
            Log.w(TAG, "expandSettings IPC failed, falling back to exec", e)
        }
        return ShellExecutor.execBool("cmd", "statusbar", "expand-settings")
    }

    override fun addTile(tileSpec: String?): Boolean {
        if (tileSpec.isNullOrBlank()) return false
        val current = getCurrentTiles()
        // The phone still uses its default tiles; writing a list of one would remove them all.
        if (current.isBlank()) return false
        val tiles = current.split(",").map { it.trim() }.toMutableList()
        if (tiles.contains(tileSpec)) return true
        tiles.add(tileSpec)
        return setTiles(tiles.joinToString(","))
    }

    override fun removeTile(tileSpec: String?): Boolean {
        if (tileSpec.isNullOrBlank()) return false
        val current = getCurrentTiles()
        if (current.isBlank()) return true
        val tiles = current.split(",").map { it.trim() }.filter { it != tileSpec }.toMutableList()
        return setTiles(tiles.joinToString(","))
    }

    override fun moveTileToPosition(tileSpec: String?, position: Int): Boolean {
        if (tileSpec.isNullOrBlank()) return false
        val current = getCurrentTiles()
        // The phone still uses its default tiles; writing a list of one would remove them all.
        if (current.isBlank()) return false
        val tiles = current.split(",").map { it.trim() }.toMutableList()
        tiles.remove(tileSpec)
        val clampedPos = position.coerceIn(0, tiles.size)
        tiles.add(clampedPos, tileSpec)
        return setTiles(tiles.joinToString(","))
    }
}
