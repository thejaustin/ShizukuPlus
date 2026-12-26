package af.shizuku.manager.utils

import af.shizuku.common.util.UserHandleCompat
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.UserManager

/**
 * Copies of the manager in other profiles (work, clone, Secure Folder) or users.
 *
 * One server serves every profile, it belongs to the copy in user 0, and that copy also asks for
 * access on behalf of apps in profiles. A second copy adds nothing: its service settings are
 * ignored (#777), and its watchdog and boot start would only compete with the main one.
 */
object ProfileCopies {
    data class Copy(
        val userId: Int,
        val userName: String,
        val packages: List<String>,
    )

    /**
     * Whether this app is such a copy. With a headless system user (some tablets and cars) nobody
     * uses user 0, so no copy is secondary there; the server makes the same exception.
     */
    @JvmStatic
    val isThisACopy: Boolean by lazy {
        UserHandleCompat.myUserId() != 0 &&
            !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && runCatching { UserManager.isHeadlessSystemUserMode() }.getOrDefault(false))
    }

    /** Android's own uninstall prompt, which only ever acts on the profile it is shown in. */
    fun askToRemoveThisCopy(context: Context) {
        context.startActivity(
            Intent(Intent.ACTION_DELETE, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Copies in other users, by asking the server. Empty when it isn't running. Blocking. */
    fun findOthers(
        context: Context,
        myUserId: Int = UserHandleCompat.myUserId(),
        run: (String) -> String? = DeviceOptimizer::runCommandOutput,
    ): List<Copy> {
        val users = parseUsers(run("pm list users").orEmpty()).filterKeys { it != myUserId }
        return users.mapNotNull { (id, name) ->
            val installed = parsePackages(run("pm list packages --user $id").orEmpty())
            if (context.packageName !in installed) return@mapNotNull null
            Copy(id, name, listOf(context.packageName) + ADD_ONS.filter { it != context.packageName && it in installed })
        }
    }

    /** Removes [copy] from its profile only. The main copy, its settings and its grants stay. Blocking. */
    fun remove(
        copy: Copy,
        myUserId: Int = UserHandleCompat.myUserId(),
        run: (String) -> String? = DeviceOptimizer::runCommandOutput,
    ): Boolean {
        require(copy.userId != myUserId)
        return copy.packages.map { run("pm uninstall --user ${copy.userId} $it")?.contains("Success") == true }.first()
    }

    internal fun parseUsers(out: String): Map<Int, String> =
        Regex("""UserInfo\{(\d+):([^:}]*)""")
            .findAll(out)
            .associate { it.groupValues[1].toInt() to it.groupValues[2] }

    internal fun parsePackages(out: String): Set<String> =
        out
            .lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:") }
            .toSet()

    // The Dhizuku add-on came along with the same installs. Compat Hub is left alone: apps in a
    // profile may need to see it, and its id is stock Shizuku's.
    private val ADD_ONS = listOf("af.shizuku.plus.dhizuku")

    /**
     * Settings that act on the one server or on the whole phone, so a copy shows them but can't
     * change them. The value is the name the server knows the switch by, or null when it isn't a
     * switch the server can report.
     */
    val SERVER_SETTINGS: Map<String, String?> =
        listOf(
            "custom_api_enabled",
            "activity_manager_plus_enabled",
            "task_manager_plus_enabled",
            "status_bar_governor_plus_enabled",
            "shell_interceptor_enabled",
            "storage_proxy_enabled",
            "package_governor_plus_enabled",
            "network_governor_plus_enabled",
            "software_keystore_fallback_enabled",
            "display_tuner_plus_enabled",
            "window_manager_plus_enabled",
            "overlay_manager_plus_enabled",
            "avf_manager_enabled",
            "continuity_bridge_enabled",
            "spoof_device_enabled",
            "ai_core_plus_enabled",
            "ai_core_master_enabled",
            "npu_acceleration_enabled",
            "native_window_crawler_enabled",
            "ai_core_experimental_enabled",
            "su_bridge_enabled",
            "root_build_prop_redirect_enabled",
            "root_auto_grant_enabled",
            "root_file_interceptor_enabled",
            "root_iptables_mocking_enabled",
            "root_magisk_mocking_enabled",
            "root_busybox_mocking_enabled",
            "overlay_fs_proxy_enabled",
            "root_kernel_ghosting_enabled",
            "root_partition_ghosting_enabled",
            "root_power_ghosting_enabled",
            "bootloader_flash_ota_enabled",
            "bootloader_fastbootd_reboot_enabled",
            "shadow_binder_enabled",
            "samsung_system_uid_escalation_enabled",
            "binder_firewall_enabled",
            "unrestricted_app_data_enabled",
            "unrestricted_personal_data_enabled",
        ).associateWith<String, String?> { it.removeSuffix("_enabled") } +
            mapOf("experimental_root_compat" to "experimental_root", "stealth_mode" to "stealth_mode") +
            listOf(
                "spoof_target",
                "custom_su_path",
                "scopes_block_shell",
                "adb_auth_timeout",
                "shadow_binder_hidden_packages",
                "automation_auto_hide_packages",
                "automation_trusted_networks",
                "root_mocking_group",
                "dhizuku_mode",
                "start_on_boot",
                "watchdog",
                "watchdog_auto_restart",
                "auto_restart_after_update",
                "startup_scripts",
                "adb_proxy_enabled",
            ).associateWith { null }
}
