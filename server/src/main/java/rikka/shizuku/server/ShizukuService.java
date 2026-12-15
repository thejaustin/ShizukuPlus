package rikka.shizuku.server;

import static android.Manifest.permission.WRITE_SECURE_SETTINGS;
import static rikka.shizuku.ShizukuApiConstants.ATTACH_APPLICATION_API_VERSION;
import static rikka.shizuku.ShizukuApiConstants.ATTACH_APPLICATION_PACKAGE_NAME;
import static rikka.shizuku.ShizukuApiConstants.BIND_APPLICATION_PERMISSION_GRANTED;
import static rikka.shizuku.ShizukuApiConstants.BIND_APPLICATION_SERVER_PATCH_VERSION;
import static rikka.shizuku.ShizukuApiConstants.BIND_APPLICATION_SERVER_SECONTEXT;
import static rikka.shizuku.ShizukuApiConstants.BIND_APPLICATION_SERVER_UID;
import static rikka.shizuku.ShizukuApiConstants.BIND_APPLICATION_SERVER_VERSION;
import static rikka.shizuku.ShizukuApiConstants.BIND_APPLICATION_SHOULD_SHOW_REQUEST_PERMISSION_RATIONALE;
import static rikka.shizuku.ShizukuApiConstants.REQUEST_PERMISSION_REPLY_ALLOWED;
import static rikka.shizuku.ShizukuApiConstants.REQUEST_PERMISSION_REPLY_IS_ONETIME;
import static rikka.shizuku.server.ServerConstants.MANAGER_APPLICATION_ID;
import static rikka.shizuku.server.ServerConstants.PERMISSION;

import android.content.Context;
import android.content.IContentProvider;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.UserInfo;
import android.ddm.DdmHandleAppName;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.util.Log;
import org.json.JSONObject;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import kotlin.collections.ArraysKt;
import af.shizuku.api.BinderContainer;
import rikka.core.util.BuildUtils;
import af.shizuku.common.util.OsUtils;
import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuApplication;
import af.shizuku.server.IVirtualMachineManager;
import af.shizuku.server.IStorageProxy;
import af.shizuku.server.IAICorePlus;
import af.shizuku.server.IWindowManagerPlus;
import af.shizuku.server.IContinuityBridge;
import af.shizuku.server.IOverlayManagerPlus;
import af.shizuku.server.INetworkGovernorPlus;
import af.shizuku.server.IActivityManagerPlus;
import af.shizuku.server.IStatusBarGovernorPlus;
import af.shizuku.server.IPackageGovernorPlus;
import af.shizuku.server.IDisplayTunerPlus;
import af.shizuku.server.IAppInspector;
import af.shizuku.server.IPrivilegedDataSource;
import af.shizuku.server.IBackupRestorePlus;
import af.shizuku.server.IApkPatcher;
import af.shizuku.server.IDeviceControlPlus;
import af.shizuku.server.ITaskManagerPlus;
import rikka.hidden.compat.ActivityManagerApis;
import rikka.hidden.compat.DeviceIdleControllerApis;
import rikka.hidden.compat.PackageManagerApis;
import rikka.hidden.compat.PermissionManagerApis;
import af.shizuku.common.compat.Android17Compat;
import af.shizuku.common.compat.InstalledPackagesCompat;
import rikka.hidden.compat.UserManagerApis;
import rikka.parcelablelist.ParcelableListSlice;
import rikka.rish.RishConfig;
import rikka.shizuku.ShizukuApiConstants;
import rikka.shizuku.server.api.IContentProviderUtils;
import rikka.shizuku.server.util.HandlerUtil;
import rikka.shizuku.server.util.Logger;
import af.shizuku.common.util.TrustedSigners;
import af.shizuku.common.util.UserHandleCompat;
import rikka.shizuku.server.ClientManager;
import rikka.shizuku.server.ClientRecord;

public class ShizukuService extends Service<ShizukuUserServiceManager, ShizukuClientManager, ShizukuConfigManager> {

    public static void main(String[] args) {
        DdmHandleAppName.setAppName("shizuku_plus_server", 0);
        // Before the config is loaded or a binder registered: two starters running close together
        // (the watchdog's and one from outside the app) could each start a server, and both would
        // then rewrite the same config file. The second one leaves here instead.
        if (!SingleInstanceGuard.acquireForProcess()) {
            LOGGER.w("another shizuku_plus_server holds the single-instance guard; pid %d exits", android.os.Process.myPid());
            System.exit(0);
            return;
        }
        // Before the config is loaded: its start-up import already asks who the manager is.
        waitSystemService("package");
        if (!ManagerFlavours.chooseAtStartUp(System.getProperty("java.class.path"))) {
            LOGGER.e("no installed manager app in user 0 started this server, exiting...");
            System.exit(ServerConstants.MANAGER_APP_NOT_FOUND);
            return;
        }
        RishConfig.setLibraryPath(System.getProperty("shizuku.library.path"));

        Looper.prepareMainLooper();
        new ShizukuService();
        Looper.loop();
    }

    private static void waitSystemService(String name) {
        while (ServiceManager.getService(name) == null) {
            try {
                LOGGER.i("service " + name + " is not started, waiting...");
                ServiceManager.class.getMethod("waitForService", String.class).invoke(null, name);
            } catch (Exception e) {
                LOGGER.w(e.getMessage(), e);
            }
        }
    }

    /**
     * The manager package in user 0, or null when it cannot be found now. Only the flavor chosen
     * at start-up (ManagerFlavours.chooseAtStartUp) is looked up.
     */
    public static ApplicationInfo getManagerApplicationInfo() {
        try {
            return ManagerFlavours.primary();
        } catch (Throwable t) {
            LOGGER.w(t, "cannot look up the manager %s", MANAGER_APPLICATION_ID);
            return null;
        }
    }

    @SuppressWarnings({"FieldCanBeLocal"})
    private final Handler mainHandler = rikka.shizuku.server.ktx.HandlerKt.getMainHandler();
    //private final Context systemContext = HiddenApiBridge.getSystemContext();
    private final ShizukuClientManager clientManager;
    private static final List<String> serverLogs = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private static final int MAX_SERVER_LOGS = 100;
    private final ShizukuConfigManager configManager;
    private volatile int managerAppId;
    // uid of the OTHER manager flavor (Plus vs Drop-In) when it is also installed and signed like
    // the manager; -1 otherwise. See ManagerFlavours and isManagerAppId().
    private volatile int secondaryManagerAppId;
    // The other flavor's APK being watched, and the listener that re-resolves it when it changes.
    private String watchedSecondaryApk;
    private ApkChangedListener secondaryApkListener;
    // uptimeMillis of the last on-demand manager-appId re-resolve (throttle; see checkCallerManagerPermission).
    private volatile long lastManagerAppIdRefresh;
    // Created on first use: none of these is needed to start serving, and loading all fifteen
    // implementation classes up front sat on the server's cold-start path.
    // Developer options that bring back the riskier third-party APIs; both default off.
    // "App data": other apps' private files (Storage Bridge, temp-debug, BackupRestorePlus).
    // "Personal data": SMS, contacts, location, clipboard, screenshots, input, logcat, reboot.
    private static final String FEATURE_UNRESTRICTED_APP_DATA = "unrestricted_app_data";
    private static final String FEATURE_UNRESTRICTED_PERSONAL_DATA = "unrestricted_personal_data";

    /**
     * What one sub-binder's getter checks before handing the binder out. The same rule is checked
     * again on every call (RiskyBinderGate in each implementation's onTransact), because a client
     * keeps the binder it was given: without the per-call check, removing an app's API scope or
     * turning the feature off only stopped apps that had not fetched the binder yet.
     */
    static final class SubBinderRule {
        final String name;
        /** Per-app API scopes the binder falls under; each one turned off refuses it. */
        final String[] scopes;
        /** Feature flag or developer option that must be on, or null. */
        final String feature;
        /** Whether the manager gets the binder while {@link #feature} or {@link #consent} is off. */
        final boolean managerAlways;
        /** A second developer option that must also be on (for example personal data), or null. */
        final String consent;

        SubBinderRule(String name, String scope, String feature, boolean managerAlways) {
            this(name, scope == null ? new String[0] : new String[] {scope}, feature, managerAlways, null);
        }

        SubBinderRule(String name, String[] scopes, String feature, boolean managerAlways, String consent) {
            this.name = name;
            this.scopes = scopes;
            this.feature = feature;
            this.managerAlways = managerAlways;
            this.consent = consent;
        }
    }

    static final SubBinderRule RULE_VIRTUAL_MACHINE_MANAGER = new SubBinderRule("VirtualMachineManager", null, "avf_manager", false);
    static final SubBinderRule RULE_STORAGE_PROXY = new SubBinderRule("StorageProxy", null, "storage_proxy", false);
    // The manager always gets AICore+ (System Hub reads getServerStats() through it).
    static final SubBinderRule RULE_AI_CORE = new SubBinderRule("AICorePlus", null, "ai_core_plus", true);
    static final SubBinderRule RULE_WINDOW_MANAGER = new SubBinderRule("WindowManagerPlus", null, "window_manager_plus", false);
    // Sends app data to other devices, so it also needs the personal-data option and scope.
    static final SubBinderRule RULE_CONTINUITY_BRIDGE = new SubBinderRule("ContinuityBridge",
            new String[] {"personal_data"}, "continuity_bridge", false, FEATURE_UNRESTRICTED_PERSONAL_DATA);
    static final SubBinderRule RULE_OVERLAY_MANAGER = new SubBinderRule("OverlayManagerPlus", null, "overlay_manager_plus", false);
    static final SubBinderRule RULE_NETWORK_GOVERNOR = new SubBinderRule("NetworkGovernorPlus", "system_settings", "network_governor_plus", false);
    static final SubBinderRule RULE_ACTIVITY_MANAGER = new SubBinderRule("ActivityManagerPlus", "activity_manager", "activity_manager_plus", false);
    static final SubBinderRule RULE_TASK_MANAGER = new SubBinderRule("TaskManagerPlus", "activity_manager", "task_manager_plus", false);
    static final SubBinderRule RULE_STATUS_BAR_GOVERNOR = new SubBinderRule("StatusBarGovernorPlus", "system_settings", "status_bar_governor_plus", false);
    static final SubBinderRule RULE_PACKAGE_GOVERNOR = new SubBinderRule("PackageGovernorPlus", "package_manager", "package_governor_plus", false);
    static final SubBinderRule RULE_DISPLAY_TUNER = new SubBinderRule("DisplayTunerPlus", "system_settings", "display_tuner_plus", false);
    static final SubBinderRule RULE_APK_PATCHER = new SubBinderRule("ApkPatcher", "package_manager", null, false);
    // The risky ones: the manager always gets them (its own backup screen uses BackupRestorePlus);
    // third-party apps only while the user has turned on the matching developer option.
    static final SubBinderRule RULE_APP_INSPECTOR = new SubBinderRule("AppInspector",
            new String[] {"activity_manager", "personal_data"}, FEATURE_UNRESTRICTED_PERSONAL_DATA, true, null);
    static final SubBinderRule RULE_PRIVILEGED_DATA_SOURCE = new SubBinderRule("PrivilegedDataSource",
            new String[] {"personal_data"}, FEATURE_UNRESTRICTED_PERSONAL_DATA, true, null);
    static final SubBinderRule RULE_BACKUP_RESTORE = new SubBinderRule("BackupRestorePlus", "package_manager", FEATURE_UNRESTRICTED_APP_DATA, true);
    static final SubBinderRule RULE_DEVICE_CONTROL = new SubBinderRule("DeviceControlPlus",
            new String[] {"system_settings", "personal_data"}, FEATURE_UNRESTRICTED_PERSONAL_DATA, true, null);

    private final Lazy<VirtualMachineManagerImpl> virtualMachineManager = new Lazy<>(() -> new VirtualMachineManagerImpl(() -> isSubBinderAllowed(RULE_VIRTUAL_MACHINE_MANAGER)));
    private final Lazy<StorageProxyImpl> storageProxy = new Lazy<>(() -> new StorageProxyImpl(
            () -> isSubBinderAllowed(RULE_STORAGE_PROXY),
            () -> isFeatureEnabled(FEATURE_UNRESTRICTED_APP_DATA),
            () -> isRiskyBinderAllowed("StorageProxy.openContentUri", FEATURE_UNRESTRICTED_PERSONAL_DATA)));
    private final AICorePlusImpl aiCorePlus;
    private final Lazy<WindowManagerPlusImpl> windowManagerPlus = new Lazy<>(() -> new WindowManagerPlusImpl(() -> isSubBinderAllowed(RULE_WINDOW_MANAGER)));
    private final Lazy<ContinuityBridgeImpl> continuityBridge = new Lazy<>(() -> new ContinuityBridgeImpl(() -> isSubBinderAllowed(RULE_CONTINUITY_BRIDGE)));
    private final Lazy<OverlayManagerPlusImpl> overlayManagerPlus = new Lazy<>(() -> new OverlayManagerPlusImpl(() -> isSubBinderAllowed(RULE_OVERLAY_MANAGER)));
    private final Lazy<NetworkGovernorPlusImpl> networkGovernorPlus = new Lazy<>(() -> new NetworkGovernorPlusImpl(() -> isSubBinderAllowed(RULE_NETWORK_GOVERNOR)));
    private final Lazy<ActivityManagerPlusImpl> activityManagerPlus = new Lazy<>(() -> new ActivityManagerPlusImpl(() -> isSubBinderAllowed(RULE_ACTIVITY_MANAGER)));
    private final Lazy<TaskManagerPlusImpl> taskManagerPlus = new Lazy<>(() -> new TaskManagerPlusImpl(() -> isSubBinderAllowed(RULE_TASK_MANAGER)));
    private final Lazy<StatusBarGovernorPlusImpl> statusBarGovernorPlus = new Lazy<>(() -> new StatusBarGovernorPlusImpl(() -> isSubBinderAllowed(RULE_STATUS_BAR_GOVERNOR)));
    private final Lazy<PackageGovernorPlusImpl> packageGovernorPlus = new Lazy<>(() -> new PackageGovernorPlusImpl(() -> isSubBinderAllowed(RULE_PACKAGE_GOVERNOR)));
    private final Lazy<DisplayTunerPlusImpl> displayTunerPlus = new Lazy<>(() -> new DisplayTunerPlusImpl(() -> isSubBinderAllowed(RULE_DISPLAY_TUNER)));
    private final Lazy<AppInspectorImpl> appInspector = new Lazy<>(() -> new AppInspectorImpl(() -> isSubBinderAllowed(RULE_APP_INSPECTOR)));
    private final Lazy<PrivilegedDataSourceImpl> privilegedDataSource = new Lazy<>(() -> new PrivilegedDataSourceImpl(() -> isSubBinderAllowed(RULE_PRIVILEGED_DATA_SOURCE)));
    private final Lazy<BackupRestorePlusImpl> backupRestorePlus = new Lazy<>(() -> new BackupRestorePlusImpl(() -> isSubBinderAllowed(RULE_BACKUP_RESTORE)));
    private final Lazy<ApkPatcherImpl> apkPatcher = new Lazy<>(() -> new ApkPatcherImpl(
            () -> isSubBinderAllowed(RULE_APK_PATCHER),
            () -> isFeatureEnabled(FEATURE_UNRESTRICTED_APP_DATA)));
    private final Lazy<DeviceControlPlusImpl> deviceControlPlus = new Lazy<>(() -> new DeviceControlPlusImpl(() -> isSubBinderAllowed(RULE_DEVICE_CONTROL)));

    // One-time backfill: re-grants the OS-level runtime permission for every already-authorized app.
    // Prior to the 741df2f4 fix (2026-07-19), grantRuntimePermission silently failed because no
    // installed package defined moe.shizuku.manager.permission.API_V23 — apps authorized before
    // that date have a ConfigManager entry but no OS grant.
    //
    // This runs exactly once (gated by ShizukuConfig.permGrantMigrationDone). Re-running on every
    // startup would silently override manual pm-revoke calls the user made outside ShizukuPlus
    // (#568). After the first pass all pre-existing apps are backfilled; new grants are issued at
    // connect time in attachApplication, so the migration is no longer needed.
    private void migratePermissionGrants() {
        if (configManager.isPermGrantMigrationDone()) {
            LOGGER.i("migratePermissionGrants: already done, skipping");
            return;
        }
        List<Integer> allowedUids = configManager.getAllowedUids();
        if (allowedUids.isEmpty()) {
            configManager.markPermGrantMigrationDone();
            return;
        }
        LOGGER.i("migratePermissionGrants: backfilling %d authorized UIDs (one-time)", allowedUids.size());
        int migrated = 0;
        for (int uid : allowedUids) {
            int userId = UserHandleCompat.getUserId(uid);
            for (String packageName : PackageManagerApis.getPackagesForUidNoThrow(uid)) {
                PackageInfo pi = Android17Compat.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId);
                if (pi == null || pi.requestedPermissions == null) continue;

                String permToGrant = null;
                if (ArraysKt.contains(pi.requestedPermissions, PERMISSION)
                        && PermissionDefiners.isTrusted(PERMISSION, this::isManagerAppId)) {
                    permToGrant = PERMISSION;
                } else if (ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_ORIGINAL)
                        && PermissionDefiners.isTrusted(ServerConstants.PERMISSION_ORIGINAL, this::isManagerAppId)) {
                    permToGrant = ServerConstants.PERMISSION_ORIGINAL;
                } else if (ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_LEGACY)
                        && PermissionDefiners.isTrusted(ServerConstants.PERMISSION_LEGACY, this::isManagerAppId)) {
                    permToGrant = ServerConstants.PERMISSION_LEGACY;
                }
                if (permToGrant == null) continue;
                ShizukuConfig.PackageEntry live = configManager.find(uid, false);
                if (live == null || !live.isAllowed() || !live.packages.contains(packageName)) continue;

                try {
                    Android17Compat.grantRuntimePermission(packageName, permToGrant, userId);
                    migrated++;
                } catch (Throwable e) {
                    LOGGER.w(e, "migratePermissionGrants: grant failed for %s (%s)", packageName, permToGrant);
                }
            }
        }
        LOGGER.i("migratePermissionGrants: backfilled %d permission(s)", migrated);
        configManager.markPermGrantMigrationDone();
    }

    private void grantManagerEssentialPermissions() {
        try {
            int userId = UserHandleCompat.getUserId(android.os.Process.myUid());
            String[] managerIds = new String[]{
                MANAGER_APPLICATION_ID,
                ServerConstants.DROPIN_APPLICATION_ID,
                ServerConstants.PLUS_APPLICATION_ID
            };
            for (String pkg : managerIds) {
                if (pkg == null) continue;
                // The other flavor's package only while it is signed like the manager, checked
                // again now, and only under the uid that check found.
                if (pkg.equals(MANAGER_APPLICATION_ID)) {
                    if (getManagerApplicationInfo() == null) continue;
                } else {
                    int checkedUid = recheckSecondaryManager();
                    if (checkedUid < 0) continue;
                    ApplicationInfo current = Android17Compat.getApplicationInfo(pkg, 0, userId);
                    if (current == null || UserHandleCompat.getAppId(current.uid) != UserHandleCompat.getAppId(checkedUid)) {
                        LOGGER.i("%s changed while it was checked; not granting it manager permissions", pkg);
                        continue;
                    }
                }
                try {
                    Android17Compat.grantRuntimePermission(pkg, WRITE_SECURE_SETTINGS, userId);
                    Android17Compat.grantRuntimePermission(pkg, "android.permission.DUMP", userId);
                    ApplicationInfo ai = Android17Compat.getApplicationInfo(pkg, 0, userId);
                    if (ai != null) {
                        // Only the ops manager features use: usage stats (automation profiles,
                        // standby-bucket check) and exact alarms (Watchdog). Doze / background
                        // exemption belongs to the visible "Device hardening & keepalive" switch.
                        // This used to set 11 ops by raw number (overlay, all-files access,
                        // install packages...), numbers that differ between Android versions.
                        setAppOpsAllowedByName(pkg, ai.uid, MANAGER_APP_OPS);
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable e) {
            LOGGER.w("grantManagerEssentialPermissions failed", e);
        }
    }

    private void disablePhantomProcessKiller() {
        if (Build.VERSION.SDK_INT < 31) return; // Only needed on Android 12+
        int uid = android.os.Process.myUid();
        if (uid != 0 && uid != 2000) {
            LOGGER.i("phantom killer: skipped (requires root or shell uid)");
            return;
        }

        // Match SettingsService's attribution; a null package fails AppOps.checkPackage.
        String callingPackage = uid == 0 ? "root" : "com.android.shell";
        IContentProvider settingsProvider = null;
        try {
            // app_process has no AMS application record: DeviceConfig's ContentResolver
            // cannot acquire this provider. Use the external-provider protocol instead.
            settingsProvider = ActivityManagerApis.getContentProviderExternal(
                    "settings", 0, null, "com.android.shell");
            if (settingsProvider == null) {
                LOGGER.i("phantom killer: skipped (settings provider unavailable)");
                return;
            }

            // Android 12L+ checks this flag for both count trimming and phantom CPU kills.
            // Settings.Global takes precedence over the SELinux-restricted system property.
            if (Build.VERSION.SDK_INT >= 32) {
                try {
                    if (putPhantomProcessSetting(settingsProvider, callingPackage, "global",
                            "settings_enable_monitor_phantom_procs", "false")) {
                        LOGGER.i("phantom killer: monitor disabled");
                        return; // No need to disable DeviceConfig sync device-wide.
                    }
                    LOGGER.i("phantom killer: monitor setting unavailable (readback mismatch)");
                } catch (Exception e) {
                    logPhantomProcessFailure("monitor setting", e);
                }
            }

            // Android 12 (or a rejected monitor setting): prevent count-based trimming.
            // ActivityManagerConstants reads activity_manager, NOT activity_manager_native_boot.
            // Keep DeviceConfig types out of this class's bytecode for pre-29 ART (#527).
            try {
                if (!putPhantomProcessSetting(settingsProvider, callingPackage, "config",
                        "activity_manager/max_phantom_processes", "2147483647")) {
                    LOGGER.i("phantom killer: process limit unavailable (readback mismatch)");
                    return;
                }
            } catch (Exception e) {
                logPhantomProcessFailure("process limit", e);
                return;
            }
            LOGGER.i("phantom killer: process limit raised (CPU monitoring unchanged)");

            // DeviceConfig.setSyncDisabled on 31/32, setSyncDisabledMode on 33+.
            // Use their provider calls, avoiding the unregistered ContentResolver again.
            try {
                Bundle extras = new Bundle();
                extras.putInt("_disabled_mode", 1); // PERSISTENT = 1; UNTIL_REBOOT = 2.
                IContentProviderUtils.callCompat(settingsProvider, callingPackage, "settings",
                        Build.VERSION.SDK_INT >= 33
                                ? "SET_SYNC_DISABLED_MODE_config" : "SET_SYNC_DISABLED_config",
                        null, extras);
                Bundle result = IContentProviderUtils.callCompat(settingsProvider, callingPackage,
                        "settings", "GET_global", "device_config_sync_disabled", null);
                if (result != null && "1".equals(result.getString("value"))) {
                    LOGGER.i("phantom killer: DeviceConfig sync disabled persistently");
                } else {
                    LOGGER.i("phantom killer: sync disable unavailable (readback mismatch)");
                }
            } catch (Exception e) {
                logPhantomProcessFailure("sync disable", e);
            }
        } catch (Throwable e) {
            // Throwable: a LinkageError on an unusual framework must not stop the server starting.
            logPhantomProcessFailure("settings provider", e);
        } finally {
            if (settingsProvider != null) {
                try {
                    ActivityManagerApis.removeContentProviderExternal("settings", null);
                } catch (Throwable e) {
                    logPhantomProcessFailure("provider release", e);
                }
            }
        }
    }

    private boolean putPhantomProcessSetting(IContentProvider provider, String callingPackage,
                                            String table, String key, String value)
            throws RemoteException {
        Bundle extras = new Bundle();
        extras.putInt("_user", 0);
        extras.putString("value", value);
        IContentProviderUtils.callCompat(provider, callingPackage, "settings",
                "PUT_" + table, key, extras);
        Bundle getExtras = new Bundle();
        getExtras.putInt("_user", 0);
        Bundle result = IContentProviderUtils.callCompat(provider, callingPackage, "settings",
                "GET_" + table, key, getExtras);
        // PUT returns null even on success; read back rather than claiming it was applied.
        return result != null && value.equals(result.getString("value"));
    }

    private void logPhantomProcessFailure(String mechanism, Throwable error) {
        String reason = error instanceof SecurityException ? "permission denied"
                : error instanceof RemoteException ? "provider IPC failed"
                : error.getClass().getSimpleName();
        LOGGER.i("phantom killer: %s unavailable (%s)", mechanism, reason);
    }

    /**
     * Applies the user's ADB authorization time limit ("system" leaves Android's own value alone,
     * "never" writes 0, otherwise a number of hours). Only an ADB-started server (uid 2000) depends
     * on that authorization, so a root server never touches it. Returns true when a value was written.
     */
    private boolean applyAdbAuthTimeout(String setting) {
        if (android.os.Process.myUid() != 2000 || setting == null || "system".equals(setting)) return false;
        String millis;
        if ("never".equals(setting)) {
            millis = "0";
        } else {
            try {
                long hours = Long.parseLong(setting);
                if (hours <= 0 || hours > 24 * 365) return false;
                millis = String.valueOf(hours * 3600_000L);
            } catch (NumberFormatException e) {
                return false;
            }
        }
        int userId = UserHandleCompat.getUserId(android.os.Process.myUid());
        IContentProvider settingsProvider;
        try {
            settingsProvider = ActivityManagerApis.getContentProviderExternal(
                    "settings", userId, null, "com.android.shell");
        } catch (Exception e) {
            LOGGER.w("failed to get settings provider", e);
            return false;
        }
        if (settingsProvider == null) return false;
        try {
            Bundle extras = new Bundle();
            extras.putString("value", millis);
            // A null calling package made SettingsProvider.isChangeAllowed() throw an NPE inside
            // system_server on Android 16, so the write used to silently never happen.
            IContentProviderUtils.callCompat(settingsProvider, "com.android.shell", "settings",
                    "PUT_global", "adb_allowed_connection_time", extras);
            LOGGER.i("ADB authorization time limit set to %s", setting);
            return true;
        } catch (Exception e) {
            LOGGER.w("failed to update adb_allowed_connection_time", e);
            return false;
        } finally {
            try {
                ActivityManagerApis.removeContentProviderExternal("settings", null);
            } catch (Throwable t) {
                LOGGER.w(t, "removeContentProviderExternal(settings)");
            }
        }
    }

    private void ensureAdbTcpPersistence() {
        try {
            int uid = android.os.Process.myUid();
            int userId = UserHandleCompat.getUserId(uid);

            // 1. The ADB authorization time limit is user-controlled ("adb_auth_timeout"); the manager
            // syncs it after connecting (see setPlusSetting), so nothing is written here.

            // 2. Only ensure active TCP port if persistent TCP mode is configured/enabled by the user
            if (uid == 2000 || uid == 0) {
                String persistPort = android.os.SystemProperties.get("persist.adb.tcp.port", "");
                String currentPort = android.os.SystemProperties.get("service.adb.tcp.port", "");
                // adbd only runs while USB or wireless debugging is on. Restarting it when stopped would
                // switch debugging back on behind the user's back.
                boolean adbdRunning = "running".equals(android.os.SystemProperties.get("init.svc.adbd", ""));
                if (adbdRunning && !persistPort.isEmpty() && !"-1".equals(persistPort) && !"0".equals(persistPort)) {
                    if (currentPort.isEmpty() || "-1".equals(currentPort) || "0".equals(currentPort)) {
                        LOGGER.i("Restoring active ADB TCP mode (port %s) from persistent configuration", persistPort);
                        android.os.SystemProperties.set("service.adb.tcp.port", persistPort);
                        android.os.SystemProperties.set("ctl.restart", "adbd");
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.w("Failed to ensure ADB TCP persistence", t);
        }
    }

    public ShizukuService() {
        super();

        // First, before anything can hand this binder to a client: the per-app scopes, the
        // firewall and the unrestricted options as the manager last set them.
        loadSecurityState(getConfigManager());

        Thread.setDefaultUncaughtExceptionHandler(this::onUncaughtException);

        HandlerUtil.setMainHandler(mainHandler);

        LOGGER.i("starting server...");

        waitSystemService("package");
        waitSystemService(Context.ACTIVITY_SERVICE);
        waitSystemService(Context.USER_SERVICE);
        waitSystemService(Context.APP_OPS_SERVICE);

        // Disable Phantom Process Killer on Android 12+ — must run after waitSystemService so the
        // ContentProvider path for the settings write has a live activity-manager binder.
        disablePhantomProcessKiller();
        ensureAdbTcpPersistence();

        ApplicationInfo ai = getManagerApplicationInfo();
        if (ai == null) {
            System.exit(ServerConstants.MANAGER_APP_NOT_FOUND);
        }

        assert ai != null;
        managerAppId = ai.uid;

        // Plus and Drop-In are the same manager codebase under two applicationIds, and a user can
        // legitimately have both installed side by side (#316). getManagerApplicationInfo() only
        // ever picks ONE as MANAGER_APPLICATION_ID, so if the other flavor is also installed, its
        // clients would otherwise fail every checkCallerManagerPermission() check with "is not
        // manager" (SHIZUKUPLUS-7C) even though it's the developer's own signed app, not a third
        // party. Track its uid too so isManagerAppId() can trust either; the other flavor counts
        // only while it is signed like the manager.
        applySecondaryManager(ManagerFlavours.resolveSecondary(), false);

        configManager = getConfigManager();
        clientManager = getClientManager();
        aiCorePlus = new AICorePlusImpl(clientManager, this, () -> isSubBinderAllowed(RULE_AI_CORE),
                () -> isRiskyBinderAllowed("AICorePlus", FEATURE_UNRESTRICTED_PERSONAL_DATA));

        watchManagerApk(ai.sourceDir);

        BinderSender.register(this);

        ((Logger) LOGGER).setEventDispatcher((priority, tag, message, throwable) -> {
            List<ClientRecord> records = new java.util.ArrayList<>(clientManager.findClients(managerAppId));
            if (secondaryManagerAppId != -1) {
                records.addAll(clientManager.findClients(secondaryManagerAppId));
            }
            for (ClientRecord record : records) {
                if (record.client != null) {
                    try {
                        JSONObject json = new JSONObject();
                        json.put("priority", priority);
                        // The manager reads a "level" string (see ShizukuApplication's
                        // addSentryEventListener) to set the Sentry event's severity; without
                        // this every forwarded event silently fell back to "error" regardless
                        // of whether it was actually just a warning.
                        json.put("level", priority >= Log.ASSERT ? "FATAL" : priority >= Log.ERROR ? "ERROR" : "WARN");
                        json.put("tag", tag);
                        json.put("message", message);
                        if (throwable != null) {
                            json.put("stacktrace", Log.getStackTraceString(throwable));
                        }
                        record.client.dispatchSentryEvent(json.toString());
                    } catch (Throwable ignored) {
                    }
                }
            }
        });

        mainHandler.post(() -> {
            grantManagerEssentialPermissions();
            migratePermissionGrants();
            // The manager first: the client pass makes a burst of provider calls, and one slow or
            // frozen app in it would otherwise hold up the manager's connection behind it.
            sendBinderToManager();
            sendBinderToClient();
        });

        // No proactive auto-grant: granting every shell-grantable permission (WRITE_SECURE_SETTINGS,
        // INSTALL_PACKAGES, ...) to every app that merely declares it handed privileges to apps the
        // user never chose. "Auto-grant" now only answers an explicit `pm grant` from a client the
        // user already allowed (see the SU bridge), and turning it off revokes what it granted.
    }

    /**
     * Revokes every grant the auto-grant feature made, tracked as "package|permission|userId"
     * ("package|permission" from older builds, which granted in the server's own user). The manager's
     * own packages are skipped: older builds' proactive scan tracked them too, and the manager's
     * essential permissions must stay.
     */
    private void revokeAutoGrantedPermissions() {
        try {
            java.util.Set<String> granted = configManager.getAutoGrantedPermissions();
            if (granted.isEmpty()) return;
            int defaultUserId = UserHandleCompat.getUserId(android.os.Process.myUid());
            int revoked = 0;
            for (String key : granted) {
                String[] parts = key.split("\\|");
                if (parts.length < 2 || parts[0].isEmpty()) continue;
                String pkg = parts[0];
                if (MANAGER_APPLICATION_ID.equals(pkg) || ServerConstants.DROPIN_APPLICATION_ID.equals(pkg)
                        || ServerConstants.PLUS_APPLICATION_ID.equals(pkg)) {
                    continue;
                }
                int userId = defaultUserId;
                if (parts.length > 2) {
                    try {
                        userId = Integer.parseInt(parts[2]);
                    } catch (NumberFormatException ignored) {
                    }
                }
                try {
                    Android17Compat.revokeRuntimePermission(pkg, parts[1], userId);
                    revoked++;
                } catch (Throwable ignored) {
                }
            }
            configManager.clearAutoGrantedPermissions();
            LOGGER.i("autoGrant: turned off, revoked %d of %d grants", revoked, granted.size());
        } catch (Throwable e) {
            LOGGER.w(e, "autoGrant: revoke failed");
        }
    }

    @Override
    public ShizukuUserServiceManager onCreateUserServiceManager() {
        // A user service runs the app's own code with Shizuku's access: it can run pm, am or
        // settings without newProcess, so no scope can be checked inside it. Like any other shell,
        // it's refused while "shell" or any tool scope is off for the app (#648: aShell
        // suspended apps through its user service with package_manager off).
        return new ShizukuUserServiceManager(uid -> {
            enforceCallingPermission("addUserService");
            return shellBlockingScope(uid, null) != null;
        }, userServiceScopeLock());
    }

    @Override
    public ShizukuClientManager onCreateClientManager() {
        return new ShizukuClientManager(getConfigManager());
    }

    @Override
    public ShizukuConfigManager onCreateConfigManager() {
        // Called from super(), before managerAppId and secondaryManagerAppId are initialized.
        return new ShizukuConfigManager(appId -> {
            ApplicationInfo primary = getManagerApplicationInfo();
            if (primary == null) return false;
            if (appId == UserHandleCompat.getAppId(primary.uid)) return true;
            int secondary = ManagerFlavours.secondaryManagerUid();
            return secondary >= 0 && appId == UserHandleCompat.getAppId(secondary);
        });
    }

    @Override
    public boolean checkCallerManagerPermission(String func, int callingUid, int callingPid) {
        int appId = UserHandleCompat.getAppId(callingUid);
        if (isManagerAppId(appId)) {
            return true;
        }
        // managerAppId is resolved once at server start. If that resolve was stale or failed - the
        // manager was reinstalled and got a new uid, or the initial lookup raced the package manager
        // / hit an Android-17 hidden-API miss before r2129 - the real manager is rejected as "is not
        // manager" and, e.g., plus-feature sync fails forever (SHIZUKUPLUS-6A). Re-resolve the manager
        // uid(s) on a miss (throttled so a denied third party can't spam package lookups) and retry,
        // so a genuine manager self-heals.
        if (refreshManagerAppIdsThrottled()) {
            return isManagerAppId(appId);
        }
        return false;
    }

    private boolean isManagerAppId(int appId) {
        int cleanAppId = UserHandleCompat.getAppId(appId);
        int cleanManagerAppId = UserHandleCompat.getAppId(managerAppId);
        int secondary = secondaryManagerAppId;
        int cleanSecondaryAppId = secondary >= 0 ? UserHandleCompat.getAppId(secondary) : -1;
        if (cleanAppId == cleanManagerAppId) {
            ApplicationInfo primary = getManagerApplicationInfo();
            return primary != null && UserHandleCompat.getAppId(primary.uid) == cleanAppId;
        }
        return cleanSecondaryAppId != -1 && cleanAppId == cleanSecondaryAppId
                && recheckSecondaryManager() == secondary;
    }

    // Re-resolve the manager (and secondary flavor) uids at most once every few seconds, to recover
    // from a stale/failed startup resolve without letting a rejected caller force unbounded package
    // lookups. Returns true if a refresh actually ran. See checkCallerManagerPermission (SHIZUKUPLUS-6A).
    private synchronized boolean refreshManagerAppIdsThrottled() {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastManagerAppIdRefresh < 5000L) {
            return false;
        }
        lastManagerAppIdRefresh = now;
        ApplicationInfo ai = getManagerApplicationInfo();
        if (ai == null) {
            return false;
        }
        updateManagerAppIds(ai);
        return true;
    }

    // Unthrottled: the APK watch calls this after an update, when the ids may really have changed
    // and a refresh a caller forced just before the update would otherwise hold it back.
    private synchronized void updateManagerAppIds(ApplicationInfo ai) {
        managerAppId = ai.uid;
        applySecondaryManager(ManagerFlavours.resolveSecondary(), true);
        LOGGER.i("Re-resolved manager appId=%d secondary=%d", managerAppId, secondaryManagerAppId);
    }

    private static final long MANAGER_APK_SETTLE_MS = 1500;

    /** The one listener on the manager's APK, so re-arming never leaves a stale one behind. */
    private final ApkChangedListener managerApkListener =
            () -> mainHandler.postDelayed(this::onManagerApkChanged, MANAGER_APK_SETTLE_MS);

    /** True while a watch that couldn't be registered is waiting to be retried. */
    private final java.util.concurrent.atomic.AtomicBoolean managerApkRetryPending =
            new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Watches the manager's APK, and keeps watching it.
     *
     * The observer fires once, so it's armed again on the APK as it is now: an update moves the
     * APK to a new folder, and an observer left on the old one would miss a later uninstall. The
     * new folder can be missing for a moment, so a failed registration is retried, and the path is
     * checked again once the package manager has settled. Adapted from Shizuku-Next
     * (rushiranpise/Shizuku-Next, Apache-2.0).
     */
    private void watchManagerApk(String sourceDir) {
        ApkChangedObservers.stop(managerApkListener);
        if (!ApkChangedObservers.start(sourceDir, managerApkListener)) {
            retryManagerApkWatch();
            return;
        }
        mainHandler.postDelayed(() -> {
            ApplicationInfo now = getManagerApplicationInfo();
            if (now == null) {
                exitManagerMissing();
                return;
            }
            if (!sourceDir.equals(now.sourceDir) || !new java.io.File(sourceDir).exists()) {
                updateManagerAppIds(now);
                watchManagerApk(now.sourceDir);
            }
        }, MANAGER_APK_SETTLE_MS);
    }

    /** Retries a watch whose APK folder wasn't there yet, without stacking retries. */
    private void retryManagerApkWatch() {
        if (!managerApkRetryPending.compareAndSet(false, true)) {
            return;
        }
        LOGGER.w("manager APK is not ready to watch, retrying...");
        mainHandler.postDelayed(() -> {
            managerApkRetryPending.set(false);
            onManagerApkChanged();
        }, MANAGER_APK_SETTLE_MS);
    }

    /** The APK changed: exits if the manager is gone, otherwise refreshes the ids and re-arms. */
    private void onManagerApkChanged() {
        ApplicationInfo now = getManagerApplicationInfo();
        if (now == null) {
            exitManagerMissing();
            return;
        }
        updateManagerAppIds(now);
        watchManagerApk(now.sourceDir);
    }

    private void exitManagerMissing() {
        LOGGER.w("manager app is uninstalled in user 0, exiting...");
        saveConfigAndExit(ServerConstants.MANAGER_APP_NOT_FOUND);
    }

    /**
     * Records what resolving the other flavor found and watches its APK, so a change re-resolves
     * it. A result that could not be read keeps the current value when {@code keepOnUnknown}
     * (a refresh), and clears it otherwise (start-up, or after its APK changed).
     */
    private synchronized void applySecondaryManager(ManagerFlavours.Secondary found, boolean keepOnUnknown) {
        if (found.uid == ManagerFlavours.UNKNOWN) {
            if (keepOnUnknown) {
                return;
            }
            secondaryManagerAppId = -1;
        } else {
            secondaryManagerAppId = found.uid;
        }
        String apk = secondaryManagerAppId >= 0 ? found.sourceDir : null;
        if (apk != null && apk.equals(watchedSecondaryApk)) {
            return;
        }
        if (secondaryApkListener == null) {
            secondaryApkListener = this::onSecondaryApkChanged;
        }
        ApkChangedObservers.stop(secondaryApkListener);
        if (watchedSecondaryApk != null) {
            LOGGER.i("stopped watching %s, the other manager flavor's APK", watchedSecondaryApk);
        }
        watchedSecondaryApk = null;
        if (apk != null && ApkChangedObservers.start(apk, secondaryApkListener)) {
            watchedSecondaryApk = apk;
            LOGGER.i("watching %s, the other manager flavor's APK", apk);
        }
    }

    private void onSecondaryApkChanged() {
        LOGGER.i("the other manager flavor's APK changed; checking it again");
        synchronized (this) {
            watchedSecondaryApk = null;
        }
        applySecondaryManager(ManagerFlavours.resolveSecondary(), false);
    }

    /** Resolves the other flavor again; its uid when it counts as the manager now, else negative. */
    private int recheckSecondaryManager() {
        ManagerFlavours.Secondary found = ManagerFlavours.resolveSecondary();
        applySecondaryManager(found, true);
        return found.uid;
    }

    private int checkCallingPermission() {
        try {
            int pid = Binder.getCallingPid();
            int uid = Binder.getCallingUid();
            if (ActivityManagerApis.checkPermission(ServerConstants.PERMISSION, pid, uid) == PackageManager.PERMISSION_GRANTED
                    && PermissionDefiners.isTrusted(ServerConstants.PERMISSION, this::isManagerAppId))
                return PackageManager.PERMISSION_GRANTED;
            if (ActivityManagerApis.checkPermission(ServerConstants.PERMISSION_LEGACY, pid, uid) == PackageManager.PERMISSION_GRANTED
                    && PermissionDefiners.isTrusted(ServerConstants.PERMISSION_LEGACY, this::isManagerAppId))
                return PackageManager.PERMISSION_GRANTED;
            if (ActivityManagerApis.checkPermission(ServerConstants.PERMISSION_ORIGINAL, pid, uid) == PackageManager.PERMISSION_GRANTED
                    && PermissionDefiners.isTrusted(ServerConstants.PERMISSION_ORIGINAL, this::isManagerAppId))
                return PackageManager.PERMISSION_GRANTED;
            return PackageManager.PERMISSION_DENIED;
        } catch (Throwable tr) {
            LOGGER.w(tr, "checkCallingPermission");
            return PackageManager.PERMISSION_DENIED;
        }
    }

    @Override
    public boolean checkCallerPermission(String func, int callingUid, int callingPid, @Nullable ClientRecord clientRecord) {
        int appId = UserHandleCompat.getAppId(callingUid);
        if (isManagerAppId(appId)) {
            return true;
        }
        if (refreshManagerAppIdsThrottled() && isManagerAppId(appId)) {
            return true;
        }
        // Already-attached clients (e.g. rish, after a successful attachApplication()) have a
        // non-null ClientRecord whose `allowed` flag is the authoritative "user granted access"
        // signal - set during attachApplication from the config entry, or later via
        // RequestPermissionActivity's result being dispatched back through
        // dispatchPermissionConfirmationResult() (record.allowed = allowed). This must be
        // checked independently of the
        // clientRecord == null branch below: that branch's fallbacks (OS permission check,
        // config-flag bridge) exist for callers enforceCallingPermission() is invoked on BEFORE
        // they've attached, and skip entirely once clientRecord is non-null - which left every
        // attached-and-authorized non-manager caller (rish included) hitting the final `return
        // false` and getting a silent SecurityException out of newProcess() (#391 follow-up).
        if (clientRecord != null) {
            if (clientRecord.allowed) {
                return true;
            }
            if (checkCallingPermission() == PackageManager.PERMISSION_GRANTED ||
                (getFlagsForUidInternal(callingUid, ConfigManager.MASK_PERMISSION, true) & ConfigManager.FLAG_ALLOWED) == ConfigManager.FLAG_ALLOWED) {
                clientRecord.allowed = true;
                return true;
            }
            return configManager.runtimeSignerAllows(callingUid, true);
        }
        if (checkCallingPermission() == PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        // Also allow if the UID was explicitly authorized (persisted grant, checked directly
        // against config rather than OS permission state). Apps that don't declare a Shizuku
        // permission in their manifest (e.g. Termux)
        // never receive grantRuntimePermission(), so checkCallingPermission() always returns
        // DENIED for them even after the user tapped "Allow". Checking configManager flags
        // directly bridges this gap without touching OS permission state.
        if ((getFlagsForUidInternal(callingUid, ConfigManager.MASK_PERMISSION, false) & ConfigManager.FLAG_ALLOWED) == ConfigManager.FLAG_ALLOWED) {
            return true;
        }
        return configManager.runtimeSignerAllows(callingUid, true);
    }

    @Override
    public void exit() {
        enforceManagerPermission("exit");
        LOGGER.i("exit");
        saveConfigAndExit(0);
    }

    /** The default uncaught-exception handler, installed first thing in the constructor. */
    void onUncaughtException(Thread thread, Throwable throwable) {
        LOGGER.e(throwable, "Uncaught exception in server thread " + thread.getName());
        try {
            // Give some time for the event to be dispatched before the process dies
            Thread.sleep(500);
        } catch (Throwable ignored) {
        }
        // configManager is null until the constructor assigns it; until then the only write that
        // can be waiting is start-up's batch, which the next start works out again.
        saveConfigAndExit(1);
    }

    /** How long an exit waits for the config write before it goes ahead without it. */
    private static final long EXIT_FLUSH_TIMEOUT_MS = 2000;

    /**
     * Writes a config change still waiting for the worker, then exits. The worker writes a change
     * the user made at once, but one made just before an exit can still be in its queue, and
     * System.exit (or the starter killing this process for a restart) would drop it. The write
     * runs on a thread of its own and the exit waits for it for at most
     * {@link #exitFlushTimeoutMillis()}, as it can wait on a write in progress or on the config
     * manager's lock, and an exit, the crash path's above all, must not hang on either. A
     * change the write did not save (it failed, or a change came after it) and a write that does
     * not finish in time are each logged, and the exit goes ahead.
     */
    private void saveConfigAndExit(int status) {
        ShizukuConfigManager config = configManager;
        if (config != null) {
            flushBeforeExit(config, exitFlushTimeoutMillis());
        }
        exitProcess(status);
    }

    /** Runs {@code config}'s flush on a thread of its own and waits for it for at most {@code timeoutMs}. */
    private static void flushBeforeExit(ShizukuConfigManager config, long timeoutMs) {
        Thread flush = new Thread(() -> {
            try {
                if (!config.flushPendingWrite()) {
                    LOGGER.e("the config could not be saved before exiting; changes since the last save are lost");
                }
            } catch (Throwable t) {
                LOGGER.e(t, "cannot write the config before exiting; changes since the last save are lost");
            }
        }, "config-flush");
        flush.setDaemon(true);
        try {
            flush.start();
        } catch (Throwable t) {
            LOGGER.w(t, "cannot start the config write before exiting");
            return;
        }
        try {
            flush.join(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (flush.isAlive()) {
            LOGGER.w("the config write did not finish within %d ms; exiting without waiting for it", timeoutMs);
        }
    }

    /** {@link #EXIT_FLUSH_TIMEOUT_MS}; a seam, so tests need not wait for it. */
    static long exitFlushTimeoutMillis() {
        return EXIT_FLUSH_TIMEOUT_MS;
    }

    /** System.exit; a seam, so tests can follow an exit path without ending the test JVM. */
    static void exitProcess(int status) {
        System.exit(status);
    }

    @Override
    public void attachUserService(IBinder binder, Bundle options) {
        enforceManagerPermission("attachUserService");

        super.attachUserService(binder, options);
    }

    @Override
    public void attachApplication(IShizukuApplication application, Bundle args) {
        if (application == null || args == null) {
            return;
        }

        String requestPackageName = args.getString(ATTACH_APPLICATION_PACKAGE_NAME);
        if (requestPackageName == null) {
            return;
        }
        int apiVersion = args.getInt(ATTACH_APPLICATION_API_VERSION, -1);

        int callingPid = Binder.getCallingPid();
        int callingUid = Binder.getCallingUid();
        boolean isManager;
        ClientRecord clientRecord = null;

        List<String> packages = PackageManagerApis.getPackagesForUidNoThrow(callingUid);
        if (!packages.contains(requestPackageName)) {
            // The UID list can briefly be empty after boot. Verify the claimed package directly
            // in that case before registering it as the caller's identity.
            PackageInfo claimed = packages.isEmpty() ? Android17Compat.getPackageInfo(
                    requestPackageName, 0, UserHandleCompat.getUserId(callingUid)) : null;
            if (!ShizukuConfigManager.isInstalledUnderUid(claimed, callingUid)
                    || !requestPackageName.equals(claimed.packageName)) {
                throw new SecurityException("Cannot verify " + requestPackageName + " for uid " + callingUid);
            }
        }

        // Either manager flavor's applicationId, from a uid that is the manager: the other flavor
        // counts only when signed like it - see secondaryManagerAppId's declaration.
        isManager = (MANAGER_APPLICATION_ID.equals(requestPackageName)
                || ServerConstants.DROPIN_APPLICATION_ID.equals(requestPackageName)
                || ServerConstants.PLUS_APPLICATION_ID.equals(requestPackageName))
                && checkCallerManagerPermission("attachApplication", callingUid, callingPid);

        if (isManager) {
            grantManagerEssentialPermissions();
        }

        synchronized (this) {
            ClientRecord existing = clientManager.findClientExact(callingUid, callingPid);
            if (existing != null && !Objects.equals(existing.client.asBinder(), application.asBinder())) {
                // A reused pid or a replacement callback starts a fresh session. A late binder
                // death callback only removes its own record.
                clientManager.getClientRecords().remove(existing);
                existing = null;
            }
            if (existing == null) {
                clientRecord = clientManager.addClient(callingUid, callingPid, application, requestPackageName, apiVersion);
                if (clientRecord == null) {
                    LOGGER.e("Add client failed");
                    return;
                }
            } else {
                clientRecord = existing;
            }
        }

        LOGGER.d("attachApplication: %s %d %d", requestPackageName, callingUid, callingPid);

        int replyServerVersion = ShizukuApiConstants.SERVER_VERSION;
        if (apiVersion == -1) {
            // ShizukuBinderWrapper has adapted API v13 in dev.rikka.shizuku:api 12.2.0, however
            // attachApplication in 12.2.0 is still old, so that server treat the client as pre 13.
            // This finally cause transactRemote fails.
            // So we can pass 12 here to pretend we are v12 server.
            replyServerVersion = 12;
        }

        Bundle reply = new Bundle();
        reply.putInt(BIND_APPLICATION_SERVER_UID, OsUtils.getUid());
        reply.putInt(BIND_APPLICATION_SERVER_VERSION, replyServerVersion);
        reply.putString(BIND_APPLICATION_SERVER_SECONTEXT, OsUtils.getSELinuxContext());
        reply.putInt(BIND_APPLICATION_SERVER_PATCH_VERSION, ShizukuApiConstants.SERVER_PATCH_VERSION);
        if (!isManager) {
            ClientRecord record = Objects.requireNonNull(clientRecord);
            // Root mode decides exactly as ADB mode does: allowed only by an existing grant (config
            // entry, trusted signer, or the runtime permission). ShizukuPlus e3b2f7f2 allowed every
            // client here when the server ran as uid 0, which gave any app privileged access with
            // no dialog; a client without a grant must call requestPermission() and get the dialog.
            if (!record.allowed) {
                if (checkCallingPermission() == PackageManager.PERMISSION_GRANTED ||
                    (getFlagsForUidInternal(callingUid, ConfigManager.MASK_PERMISSION, true) & ConfigManager.FLAG_ALLOWED) == ConfigManager.FLAG_ALLOWED) {
                    record.allowed = true;
                }
            }
            reply.putBoolean(BIND_APPLICATION_PERMISSION_GRANTED, record.allowed || configManager.runtimeSignerAllows(callingUid, true));
            reply.putBoolean(BIND_APPLICATION_SHOULD_SHOW_REQUEST_PERMISSION_RATIONALE, false);
            try {
                if (getManagerApplicationInfo() != null) {
                    Android17Compat.grantRuntimePermission(MANAGER_APPLICATION_ID,
                            WRITE_SECURE_SETTINGS, UserHandleCompat.getUserId(callingUid));
                }
            } catch (Throwable e) {
                LOGGER.w(e, "grant WRITE_SECURE_SETTINGS");
            }
        }
        try {
            // Guards against Android's Cached Apps Freezer (12+): if requestPackageName backgrounds
            // between firing attachApplication and us processing it, this reentrant callback into its
            // own (now possibly-frozen) process can silently fail - "sent binder code 1 ... to frozen
            // apps and got error -74" (see #371). The temp allowlist exempts the UID from Doze AND
            // clears OomAdjuster's freeze state (SHOULD_NOT_FREEZE_REASON_UID_ALLOWLISTED), so the
            // same call already used before sendBinderToUserApp doubles as a freezer guard here.
            DeviceIdleControllerApis.addPowerSaveTempWhitelistApp(requestPackageName, 30 * 1000,
                    UserHandleCompat.getUserId(callingUid), 316/* PowerExemptionManager#REASON_SHELL */, "shell");
        } catch (Throwable e) {
            LOGGER.w(e, "Failed to add %s to power save temp whitelist before bindApplication", requestPackageName);
        }
        if (!isManager) dispatchLog(requestPackageName, "Connected to Shizuku");
        try {
            // Normal path: IShizukuApplication is now moe.shizuku.server.IShizukuApplication, matching
            // what rikka clients implement, so this transacts under the descriptor they expect.
            application.bindApplication(reply);
        } catch (Throwable e) {
            // The whitelist call above only *requests* an unfreeze - it doesn't guarantee the freeze
            // state has actually cleared before this reentrant call runs in the same call stack, so
            // the very first attempt can still lose the race (#371). Retry on the same backoff used
            // for ClientRecord.dispatchRequestPermissionResult / UserServiceRecord.broadcastBinderReceived
            // before falling through to the legacy-descriptor path, which is a rare last resort, not
            // the primary recovery mechanism.
            LOGGER.w(e, "bindApplication failed for %s, scheduling retry", requestPackageName);
            scheduleBindApplicationRetry(application, reply, requestPackageName, UserHandleCompat.getUserId(callingUid), 0);
        }
    }

    // Mirrors UserServiceRecord.RETRY_DELAYS_MS — see that declaration for the rationale.
    private static final long[] BIND_APPLICATION_RETRY_DELAYS_MS = {300, 1000, 3000, 9000};

    private static void scheduleBindApplicationRetry(IShizukuApplication application, Bundle reply,
                                                       String requestPackageName, int userId, int attempt) {
        HandlerUtil.getMainHandler().postDelayed(() -> {
            IBinder binder = application.asBinder();
            if (binder != null && !binder.isBinderAlive()) {
                LOGGER.w("Skipping bindApplication retry for %s: binder is dead", requestPackageName);
                return;
            }
            // Re-apply the whitelist on each retry: the initial addPowerSaveTempWhitelistApp()
            // in attachApplication() may have been called while the process was still frozen,
            // and some OEM schedulers (Xiaomi/Samsung) need the signal refreshed to actually
            // clear the freeze state by retry time.
            try {
                DeviceIdleControllerApis.addPowerSaveTempWhitelistApp(requestPackageName, 30 * 1000,
                        userId, 316, "shell");
            } catch (Throwable ignored) {
            }
            try {
                application.bindApplication(reply);
            } catch (Throwable retryError) {
                if (attempt + 1 < BIND_APPLICATION_RETRY_DELAYS_MS.length) {
                    LOGGER.w(retryError, "Retry %d failed for bindApplication to %s, scheduling next retry", attempt + 1, requestPackageName);
                    scheduleBindApplicationRetry(application, reply, requestPackageName, userId, attempt + 1);
                } else {
                    // Belt-and-suspenders fallback, kept from when this interface lived under
                    // af.shizuku.server and the descriptor mismatched: re-send bindApplication by
                    // hand-writing the moe token. Should no longer be reached for descriptor reasons
                    // now that the AIDL package matches - only exercised once backoff is exhausted.
                    LOGGER.w("All bindApplication retries failed for %s, trying legacy descriptor", requestPackageName);
                    try {
                        Parcel data = Parcel.obtain();
                        try {
                            data.writeInterfaceToken("moe.shizuku.server.IShizukuApplication");
                            // 1 = bindApplication(Bundle)
                            data.writeInt(1);
                            reply.writeToParcel(data, 0);
                            application.asBinder().transact(1, data, null, IBinder.FLAG_ONEWAY);
                            LOGGER.i("Successfully sent bindApplication via legacy descriptor to " + requestPackageName);
                        } finally {
                            data.recycle();
                        }
                    } catch (Throwable e2) {
                        LOGGER.e(e2, "attachApplication legacy also failed for " + requestPackageName);
                    }
                }
            }
        }, BIND_APPLICATION_RETRY_DELAYS_MS[attempt]);
    }

    private final java.util.Map<String, Boolean> featureEnabledMap = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, String> plusSettingsMap = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The flags and settings that restrict clients, or lift a restriction, and so must not fall
     * back to their defaults when the server restarts: they are stored in the config file as the
     * manager pushes them and read back by {@link #loadSecurityState} before anyone is served.
     * Flags are stored without the "_enabled" suffix ({@link #isFeatureEnabled} reads either).
     * Everything else the manager pushes stays in memory only.
     */
    static final java.util.Set<String> PERSISTED_FEATURES = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList(
            "binder_firewall", FEATURE_UNRESTRICTED_APP_DATA, FEATURE_UNRESTRICTED_PERSONAL_DATA)));
    static final java.util.Set<String> PERSISTED_SETTINGS = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList(
            "per_app_disabled_scopes", "firewall_blocked_descriptors",
            "scopes_block_shell", "shell_allowed_packages")));

    /**
     * "false" lets apps with a tool scope off keep running shell commands (the scope then only
     * covers the matching Binder APIs). Missing or anything else: such apps get no shell.
     */
    static final String SETTING_SCOPES_BLOCK_SHELL = "scopes_block_shell";
    /** Packages, ';'-separated, that keep shell access with a tool scope off. Never "shell" itself. */
    static final String SETTING_SHELL_ALLOWED_PACKAGES = "shell_allowed_packages";
    /** The settings that decide who gets shell; a change to any of them re-checks user services. */
    private static final java.util.Set<String> SHELL_ACCESS_SETTINGS = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList(
            "per_app_disabled_scopes", SETTING_SCOPES_BLOCK_SHELL, SETTING_SHELL_ALLOWED_PACKAGES)));

    // Set once the manager pushes the persistent "binder_firewall_persistent" switch separately
    // from live "binder_firewall" effective state (which may carry temporary automation overrides).
    private volatile boolean binderFirewallPersistentManaged = false;

    // Serializes per_app_disabled_scopes updates + stopUserServicesWithoutShellAccess against
    // ShizukuUserServiceManager.addUserService so a racing start cannot slip past the stop.
    // Static: Service() creates the user service manager before this class's instance fields
    // are initialized, so an instance field would still be null there and the two sides would
    // end up holding different locks.
    private static final Object USER_SERVICE_SCOPE_LOCK = new Object();

    Object userServiceScopeLock() {
        return USER_SERVICE_SCOPE_LOCK;
    }

    private static String featureKeyWithoutSuffix(String key) {
        return key != null && key.endsWith("_enabled") ? key.substring(0, key.length() - "_enabled".length()) : key;
    }

    /**
     * Applies the security state stored in the config file. Without it a server started at boot
     * or by the watchdog ran with no per-app scopes and no firewall until the manager connected
     * and pushed them, and a restricted client that attached first was unrestricted. The
     * manager's push still overwrites each value (and stores the new one). A key in the file
     * that is not one the server stores is ignored.
     */
    void loadSecurityState(ShizukuConfigManager config) {
        try {
            for (java.util.Map.Entry<String, Boolean> e : config.getSecurityFeatures().entrySet()) {
                if (e.getValue() != null && PERSISTED_FEATURES.contains(e.getKey())) {
                    featureEnabledMap.put(e.getKey(), e.getValue());
                }
            }
            for (java.util.Map.Entry<String, String> e : config.getSecuritySettings().entrySet()) {
                if (e.getValue() != null && PERSISTED_SETTINGS.contains(e.getKey())) {
                    plusSettingsMap.put(e.getKey(), e.getValue());
                }
            }
            LOGGER.i("security state from the config file: firewall=%b, per-app scope rules=%b, unrestricted app data=%b, personal data=%b",
                    isFeatureEnabled("binder_firewall"), hasPerAppScopeRules(),
                    isFeatureEnabled(FEATURE_UNRESTRICTED_APP_DATA), isFeatureEnabled(FEATURE_UNRESTRICTED_PERSONAL_DATA));
        } catch (Throwable tr) {
            LOGGER.e(tr, "can't apply the stored security state; the server runs with its defaults until the manager syncs");
        }
    }

    private boolean isFeatureEnabled(String key) {
        // Hot path (several checks per transactRemote): one get per candidate key, no
        // containsKey + get double lookups or unboxing a value that could race to null.
        Boolean value = featureEnabledMap.get(key);
        if (value != null) return value;
        // The manager and the server don't always agree on whether a feature key carries the
        // "_enabled" suffix. Normalize in BOTH directions so a caller checking "foo_enabled"
        // still resolves a value the manager synced as "foo" (and vice versa).
        value = key.endsWith("_enabled")
                ? featureEnabledMap.get(key.substring(0, key.length() - "_enabled".length()))
                : featureEnabledMap.get(key + "_enabled");
        if (value != null) return value;
        // Until the manager syncs its flags, match the manager's own defaults. su_bridge and
        // root_magisk_mocking default to OFF there, so they must not be ON here either: a server
        // started by the watchdog or at boot would otherwise run them even for a user who turned
        // them off. Only features that default on in the manager default on here.
        if (key.equals("shell_interceptor") || key.equals("task_manager_plus")) {
            return true;
        }
        return featureEnabledMap.getOrDefault(key, false);
    }

    @Override
    public boolean checkPlusFeatureEnabled(String key) {
        // Service.transactRemote only calls isBinderCallBlocked() when "binder_firewall" reads on.
        // Per-app API scopes (#645) are enforced there too, so report the gate open whenever any
        // app has a scope turned off; isBinderCallBlocked() still checks the real firewall flag
        // before applying the general firewall rules.
        if ("binder_firewall".equals(key) && hasPerAppScopeRules()) return true;
        return isFeatureEnabled(key);
    }

    private boolean hasPerAppScopeRules() {
        String serialized = plusSettingsMap.get("per_app_disabled_scopes");
        return serialized != null && !serialized.trim().isEmpty();
    }

    /**
     * Translate a per-app iptables rule ("... --uid-owner <uid> ...") into a real framework
     * restriction. Firewall apps (AFWall+, NetGuard shell mode) emit these to block a UID's
     * traffic, but shell UID (2000) cannot touch kernel netfilter tables. INetworkPolicyManager
     * and `cmd netpolicy` can genuinely restrict the UID instead.
     *
     * @return true if a real policy change was applied; false if there was nothing to map
     *         (no --uid-owner) or every mapping attempt failed, so the caller can fall back.
     */
    private boolean mapIptablesToNetworkPolicy(String[] cmd) {
        if (cmd == null) return false;
        String fullCmd = String.join(" ", cmd);
        if (!fullCmd.contains("--uid-owner")) return false;

        int index = -1;
        for (int i = 0; i < cmd.length; i++) {
            if (cmd[i].equals("--uid-owner")) { index = i + 1; break; }
        }
        if (index == -1 || index >= cmd.length) return false;

        int uid;
        try {
            uid = Integer.parseInt(cmd[index]);
        } catch (NumberFormatException e) {
            return false;
        }
        // -A/-I add a rule (restrict); -D deletes it (unrestrict).
        boolean restricted = !fullCmd.contains("-D");
        boolean applied = false;

        // Layer 1: INetworkPolicyManager.setUidPolicy (1 = POLICY_REJECT_METERED_BACKGROUND).
        // Only blocks metered *background* data. A firewall app that issues a DROP rule
        // expects a broader block, so we stack the data-saver blacklist (layer 2) on top.
        try {
            IBinder binder = ServiceManager.getService("netpolicy");
            if (binder != null) {
                Object service = Class.forName("android.net.INetworkPolicyManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
                int policy = restricted ? 1 : 0;
                service.getClass().getMethod("setUidPolicy", int.class, int.class).invoke(service, uid, policy);
                LOGGER.i("SUBridge: mapped iptables --uid-owner %d to NetworkPolicy metered-bg (restricted=%b)", uid, restricted);
                applied = true;
            }
        } catch (Exception e) {
            LOGGER.w(e, "SUBridge: setUidPolicy mapping failed for uid %d, relying on cmd netpolicy", uid);
        }

        // Layer 2: `cmd netpolicy` data-saver blacklist — broader per-UID metered block,
        // runnable at shell UID. Applied in addition to layer 1 when restricting, and
        // removed when unrestricting. Best-effort; failure just leaves layer 1 in place.
        java.lang.Process p = null;
        try {
            String action = restricted ? "add" : "remove";
            p = Runtime.getRuntime().exec(new String[]{
                "cmd", "netpolicy", action, "restrict-background-blacklist", String.valueOf(uid)});
            if (p.waitFor() == 0) {
                LOGGER.i("SUBridge: mapped iptables --uid-owner %d via cmd netpolicy blacklist (restricted=%b)", uid, restricted);
                applied = true;
            }
        } catch (Exception e) {
            LOGGER.w(e, "SUBridge: cmd netpolicy fallback failed for uid %d", uid);
        } finally {
            if (p != null) p.destroy();
        }
        return applied;
    }

    private boolean isAppScopeDisabled(int uid, String callingPkg, String scope) {
        if (isManagerAppId(UserHandleCompat.getAppId(uid))) return false;
        String serialized = plusSettingsMap.get("per_app_disabled_scopes");
        if (serialized == null || serialized.isEmpty()) return false;
        java.util.List<String> candidatePackages = scopeCandidatePackages(uid, callingPkg);
        if (candidatePackages.isEmpty()) return false;
        return disabledScopes(serialized, candidatePackages).contains(scope);
    }

    /** The packages whose scope rules bind this caller. */
    private java.util.List<String> scopeCandidatePackages(int uid, String callingPkg) {
        java.util.List<String> candidatePackages = new java.util.ArrayList<>();
        if (callingPkg != null && !callingPkg.isEmpty() && !"unknown".equals(callingPkg)) {
            candidatePackages.add(callingPkg);
        } else {
            for (ClientRecord cr : clientManager.findClients(uid)) {
                if (cr.packageName != null && !candidatePackages.contains(cr.packageName)) {
                    candidatePackages.add(cr.packageName);
                }
            }
        }
        // A caller that never attached has no client record; it is still bound by the rules for
        // its packages, or it could skip every scope just by not attaching.
        if (candidatePackages.isEmpty()) {
            candidatePackages.addAll(PackageManagerApis.getPackagesForUidNoThrow(uid));
        }
        return candidatePackages;
    }

    /** The scopes per_app_disabled_scopes ({@code pkg:scope|scope;...}) turns off for any of {@code packages}. */
    static java.util.Set<String> disabledScopes(@Nullable String serialized, java.util.Collection<String> packages) {
        java.util.Set<String> scopes = new java.util.HashSet<>();
        if (serialized == null || serialized.isEmpty()) return scopes;
        for (String entry : serialized.split(";")) {
            int colon = entry.indexOf(':');
            if (colon <= 0) continue;
            String pkg = entry.substring(0, colon).trim();
            if (!packages.contains(pkg)) continue;
            for (String s : entry.substring(colon + 1).split("\\|")) {
                String scope = s.trim();
                if (!scope.isEmpty()) scopes.add(scope);
            }
        }
        return scopes;
    }

    static java.util.Set<String> splitPackages(@Nullable String serialized) {
        java.util.Set<String> packages = new java.util.HashSet<>();
        if (serialized == null || serialized.isEmpty()) return packages;
        for (String p : serialized.split(";")) {
            String pkg = p.trim();
            if (!pkg.isEmpty()) packages.add(pkg);
        }
        return packages;
    }

    /**
     * The one rule for who may run commands, used by every shell route and by the user-service
     * stop: the scope that takes shell away from {@code packages}, or null.
     *
     * <ul>
     *   <li>"shell" off always takes it away.</li>
     *   <li>A tool scope off takes it away unless the user turned that off for everyone
     *       ({@code toolScopesBlockShell} false) or for this app ({@code allowed} holds one of
     *       its packages).</li>
     * </ul>
     */
    @Nullable
    static String blockingScope(java.util.Set<String> disabled, java.util.Collection<String> packages,
                                boolean toolScopesBlockShell, java.util.Set<String> allowed) {
        if (disabled.contains("shell")) return "shell";
        if (!toolScopesBlockShell) return null;
        for (String pkg : packages) {
            if (allowed.contains(pkg)) return null;
        }
        for (String scope : TOOL_SCOPES) {
            if (disabled.contains(scope)) return scope;
        }
        return null;
    }

    private boolean toolScopesBlockShell() {
        return !"false".equals(plusSettingsMap.get(SETTING_SCOPES_BLOCK_SHELL));
    }

    /**
     * The per-app scopes that stand for a command-line tool: package_manager (pm), activity_manager
     * (am), appops and system_settings (settings, svc). With any of them off the app gets no shell
     * at all, see {@link #shellBlockingScope}.
     */
    static final List<String> TOOL_SCOPES = java.util.Collections.unmodifiableList(java.util.Arrays.asList(
            "package_manager", "activity_manager", "appops", "system_settings"));

    /**
     * The scope that takes shell access away from this caller: "shell", or the first tool scope
     * that is off; null when it may run commands.
     *
     * <p>A tool scope used to be enforced on newProcess by looking for the tool's name in the
     * command line. That cannot be made to hold: {@code cmd <service>}, content, dumpsys, wm,
     * device_config, a glob (/system/bin/p?), a brace expansion or a script file reach the same
     * services without the name ever appearing. So the rule is by caller, not by command: while
     * any tool scope is off, every way of running a command for the app is refused (newProcess
     * and the SU bridge inside it, rish, user services).
     *
     * @param callingPkg the caller's package when known, otherwise null (looked up by uid)
     */
    @Nullable
    String shellBlockingScope(int uid, String callingPkg) {
        if (isManagerAppId(UserHandleCompat.getAppId(uid))) return null;
        String serialized = plusSettingsMap.get("per_app_disabled_scopes");
        if (serialized == null || serialized.isEmpty()) return null;
        java.util.List<String> packages = scopeCandidatePackages(uid, callingPkg);
        if (packages.isEmpty()) return null;
        return blockingScope(disabledScopes(serialized, packages), packages, toolScopesBlockShell(),
                splitPackages(plusSettingsMap.get(SETTING_SHELL_ALLOWED_PACKAGES)));
    }

    /**
     * Throws when {@link #shellBlockingScope} names a scope for this caller.
     *
     * @param route what was asked for, for the log line: "newProcess", "rish"
     */
    // Static: one server per process, and it is there before any field initializer has run.
    private static final java.util.Map<String, Long> shellRefusalLogged = new java.util.concurrent.ConcurrentHashMap<>();

    void enforceShellAllowed(int uid, String callingPkg, String route) {
        String scope = shellBlockingScope(uid, callingPkg);
        if (scope == null) return;
        String who = callingPkg != null && !"unknown".equals(callingPkg) ? callingPkg : "uid " + uid;
        LOGGER.w("%s refused for %s (UID=%d): its '%s' API scope is off, which takes away its shell",
                route, who, uid, scope);
        // Tell the user once a minute per app and route; apps that retry in a loop would flood the log.
        long now = android.os.SystemClock.elapsedRealtime();
        Long last = shellRefusalLogged.get(uid + "/" + route);
        if (last == null || now - last >= 60_000L) {
            shellRefusalLogged.put(uid + "/" + route, now);
            try {
                dispatchLog(callingPkg != null && !"unknown".equals(callingPkg) ? callingPkg : "uid " + uid,
                        "Shell command refused: its '" + scope + "' access is off");
            } catch (Throwable ignored) {
            }
        }
        throw new SecurityException("Permission denied: shell commands are refused for " + who
                + " while its '" + scope + "' API scope is off in Shizuku+");
    }

    /**
     * Stops the user services of every package that {@code serialized} (per_app_disabled_scopes)
     * leaves without shell access. addUserService refuses new ones; without this a service
     * started before the scope was turned off would keep running the app's code as Shizuku+.
     */
    private void stopUserServicesWithoutShellAccess() {
        String serialized = plusSettingsMap.get("per_app_disabled_scopes");
        if (serialized == null || serialized.isEmpty()) return;
        boolean toolScopesBlock = toolScopesBlockShell();
        java.util.Set<String> allowed = splitPackages(plusSettingsMap.get(SETTING_SHELL_ALLOWED_PACKAGES));
        for (String entry : serialized.split(";")) {
            int colon = entry.indexOf(':');
            if (colon <= 0) continue;
            String pkg = entry.substring(0, colon).trim();
            java.util.List<String> one = java.util.Collections.singletonList(pkg);
            if (blockingScope(disabledScopes(serialized, one), one, toolScopesBlock, allowed) == null) continue;
            try {
                getUserServiceManager().removeUserServicesForPackage(pkg);
            } catch (Throwable tr) {
                LOGGER.w(tr, "stopping user services of %s after a scope change", pkg);
            }
        }
    }

    @Override
    protected boolean isBinderCallBlocked(int uid, String descriptor, int code) {
        // The manager app (the owner of this service) is always allowed
        if (isManagerAppId(UserHandleCompat.getAppId(uid))) return false;

        // Per-app granular API scope firewall (#645)
        if (descriptor != null) {
            String requiredScope = null;
            if (descriptor.startsWith("android.content.pm.IPackage")) {
                requiredScope = "package_manager";
            } else if ("android.app.IActivityManager".equals(descriptor) || "android.app.IActivityTaskManager".equals(descriptor)) {
                requiredScope = "activity_manager";
            } else if ("com.android.internal.app.IAppOpsService".equals(descriptor) || "android.permission.IPermissionManager".equals(descriptor)) {
                requiredScope = "appops";
            } else if ("android.os.IPowerManager".equals(descriptor)) {
                requiredScope = "system_settings";
            }
            if (requiredScope != null && isAppScopeDisabled(uid, null, requiredScope)) {
                LOGGER.w("Binder call blocked by per-app scope '%s': UID=%d, Descriptor=%s, Code=%d", requiredScope, uid, descriptor, code);
                // Thrown here rather than returning true: the caller's message would blame the
                // Binder Firewall, which the user may never have turned on.
                throw new SecurityException("Permission denied: this app's '" + requiredScope
                        + "' API scope is off in Shizuku+");
            }
        }

        if (!isFeatureEnabled("binder_firewall")) return false;

        boolean isBlocked = false;

        // Block power actions for all other apps if firewall is active. Codes are looked up by
        // method name: raw numbers differ between Android versions and blocked ordinary calls,
        // which crashed callers like Canta (#346).
        if ("android.os.IPowerManager".equals(descriptor)) {
            if (FIREWALL_POWER_MANAGER_CODES.contains(code)) isBlocked = true;
        } else if ("android.app.IActivityManager".equals(descriptor)) {
            if (FIREWALL_ACTIVITY_MANAGER_CODES.contains(code)) isBlocked = true;
        }

        // Dynamic policy from settings
        String blockedDescriptors = plusSettingsMap.get("firewall_blocked_descriptors");
        if (blockedDescriptors != null && !blockedDescriptors.isEmpty()) {
            for (String blocked : blockedDescriptors.split(",")) {
                if (descriptor.equals(blocked.trim())) isBlocked = true;
            }
        }

        if (isBlocked) {
            LOGGER.w("Binder call blocked: UID=%d, Descriptor=%s, Code=%d", uid, descriptor, code);
        }

        return isBlocked;
    }

    private static final java.util.Set<Integer> FIREWALL_POWER_MANAGER_CODES =
            transactionCodes("android.os.IPowerManager$Stub", "reboot", "rebootSafeMode", "shutdown");
    private static final java.util.Set<Integer> FIREWALL_ACTIVITY_MANAGER_CODES =
            transactionCodes("android.app.IActivityManager$Stub", "shutdown", "restart");

    /** Transaction codes of the named methods on this device; methods it doesn't have are skipped. */
    static java.util.Set<Integer> transactionCodes(String stubClass, String... methods) {
        java.util.Set<Integer> codes = new java.util.HashSet<>();
        try {
            Class<?> stub = Class.forName(stubClass);
            for (String method : methods) {
                try {
                    java.lang.reflect.Field f = stub.getDeclaredField("TRANSACTION_" + method);
                    f.setAccessible(true);
                    codes.add(f.getInt(null));
                } catch (Exception ignore) {}
            }
        } catch (Throwable t) {
            LOGGER.w("Firewall: no transaction codes from %s", stubClass);
        }
        return java.util.Collections.unmodifiableSet(codes);
    }

    private static int TRANSACTION_getPackageInfo = -1;
    private static int TRANSACTION_getApplicationInfo = -1;
    private static int TRANSACTION_getPackageUid = -1;

    static {
        try {
            Class<?> stub = Class.forName("android.content.pm.IPackageManager$Stub");
            try {
                java.lang.reflect.Field f1 = stub.getDeclaredField("TRANSACTION_getPackageInfo");
                f1.setAccessible(true);
                TRANSACTION_getPackageInfo = f1.getInt(null);
            } catch (Exception ignore) {}
            try {
                java.lang.reflect.Field f2 = stub.getDeclaredField("TRANSACTION_getApplicationInfo");
                f2.setAccessible(true);
                TRANSACTION_getApplicationInfo = f2.getInt(null);
            } catch (Exception ignore) {}
            try {
                java.lang.reflect.Field f3 = stub.getDeclaredField("TRANSACTION_getPackageUid");
                f3.setAccessible(true);
                TRANSACTION_getPackageUid = f3.getInt(null);
            } catch (Exception ignore) {}
        } catch (Throwable t) {
            LOGGER.e(t, "Shadow: Failed to dynamically look up IPackageManager transaction codes");
        }
    }

    @Override
    protected boolean handleShadowBinderTransaction(IBinder target, int code, Parcel data, Parcel reply, int flags) {
        try {
            // Cached: transactRemote already resolved it, so no second IPC round-trip here.
            String descriptor = descriptorOf(target);
            // Shadowing IPackageManager to hide specific apps or spoof Magisk presence
            if ("android.content.pm.IPackageManager".equals(descriptor)) {
                // Save position to restore if we don't handle it
                int pos = data.dataPosition();
                data.setDataPosition(0);
                
                String packageName = null;
                try {
                    data.enforceInterface(descriptor);
                    packageName = data.readString();
                } catch (Exception e) {
                    // Fallback or ignore
                }
                
                // Restore position immediately after reading what we need
                data.setDataPosition(pos);

                // Spoof original Shizuku package to fix #248 and #249 (client app hardcoded checks)
                boolean isShizukuSpoof = "moe.shizuku.privileged.api".equals(packageName);

                // Stealth mode: hide ShizukuPlus/Shizuku manager packages from security SDKs
                boolean isStealthHide = isFeatureEnabled("stealth_mode") && packageName != null &&
                    (packageName.equals(ServerConstants.MANAGER_APPLICATION_ID) ||
                     packageName.equals(ServerConstants.DROPIN_APPLICATION_ID) ||
                     packageName.equals(ServerConstants.PLUS_APPLICATION_ID));

                if (!isFeatureEnabled("shadow_binder") && !isFeatureEnabled("root_magisk_mocking") && !isShizukuSpoof && !isStealthHide) return false;

                // Binder-level Magisk & Framework Spoofing
                if ((isFeatureEnabled("root_magisk_mocking") && packageName != null && 
                    (packageName.equals("com.topjohnwu.magisk") || 
                     packageName.equals("org.lsposed.manager") || 
                     packageName.equals("eu.chainfire.supersu"))) || isShizukuSpoof) {
                     
                    LOGGER.i("Shadow: Spoofing package presence from IPackageManager call for %s (code %d)", packageName, code);
                    try {
                        android.content.pm.PackageInfo info = new android.content.pm.PackageInfo();
                        info.packageName = packageName;
                        info.versionName = "26.4";
                        info.versionCode = 26400;
                        info.applicationInfo = new android.content.pm.ApplicationInfo();
                        info.applicationInfo.packageName = packageName;
                        info.applicationInfo.sourceDir = "/data/app/" + packageName + "-mocked/base.apk";
                        info.applicationInfo.flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM;

                        if (code == TRANSACTION_getPackageInfo) {
                            reply.writeNoException();
                            reply.writeTypedObject(info, 1);
                            return true;
                        } else if (code == TRANSACTION_getApplicationInfo) {
                            reply.writeNoException();
                            reply.writeTypedObject(info.applicationInfo, 1);
                            return true;
                        } else if (TRANSACTION_getPackageUid != -1 && code == TRANSACTION_getPackageUid) {
                            reply.writeNoException();
                            reply.writeInt(10000); // Mock UID
                            return true;
                        }
                        // Fallback: let the system handle it or return false
                        return false;
                    } catch (Exception e) {
                        LOGGER.e("Shadow: Failed to spoof package %s", packageName);
                    }
                }
                // Stealth mode hides ShizukuPlus/Shizuku from any PM query without touching shadow_binder list
                if (isStealthHide) {
                    boolean matchPackageInfo = TRANSACTION_getPackageInfo != -1 && code == TRANSACTION_getPackageInfo;
                    boolean matchApplicationInfo = TRANSACTION_getApplicationInfo != -1 && code == TRANSACTION_getApplicationInfo;
                    boolean matchPackageUid = TRANSACTION_getPackageUid != -1 && code == TRANSACTION_getPackageUid;
                    if (matchPackageInfo || matchApplicationInfo || matchPackageUid) {
                        LOGGER.i("Stealth: Hiding %s from IPackageManager call (code %d)", packageName, code);
                        reply.writeNoException();
                        if (matchPackageUid) {
                            reply.writeInt(-1);
                        } else {
                            reply.writeTypedObject(null, 0);
                        }
                        return true;
                    }
                }

                String hiddenPackages = plusSettingsMap.get("shadow_hidden_packages");
                if (hiddenPackages != null && packageName != null && !packageName.isEmpty()) {
                    boolean shouldHide = false;
                    for (String p : hiddenPackages.split(",")) {
                        if (packageName.equals(p.trim())) {
                            shouldHide = true;
                            break;
                        }
                    }

                    if (shouldHide) {
                        // Guard: only intercept codes resolved at runtime; -1 means reflection
                        // failed, and matching -1 could intercept unrelated binder calls (#444).
                        boolean matchPackageInfo = TRANSACTION_getPackageInfo != -1 && code == TRANSACTION_getPackageInfo;
                        boolean matchApplicationInfo = TRANSACTION_getApplicationInfo != -1 && code == TRANSACTION_getApplicationInfo;
                        boolean matchPackageUid = TRANSACTION_getPackageUid != -1 && code == TRANSACTION_getPackageUid;
                        if (matchPackageInfo || matchApplicationInfo || matchPackageUid) {
                            LOGGER.i("Shadow: Hiding package %s from IPackageManager call (code %d)", packageName, code);
                            reply.writeNoException();
                            if (matchPackageUid) {
                                // Android returns -1 for "package not found" from getPackageUid();
                                // returning 0 (root UID) or anything else breaks callers (#444).
                                reply.writeInt(-1);
                            } else {
                                reply.writeTypedObject(null, 0); // null ApplicationInfo/PackageInfo
                            }
                            return true;
                        }
                    }
                }
            }
            
            // Shadowing IActivityManager to mock process states
            if ("android.app.IActivityManager".equals(descriptor)) {
                // Future expansion: hide processes from Task Manager
            }
            
        } catch (Exception e) {
            LOGGER.e("Shadow Binder error", e);
        }

        return false;
    }

    @Override
    public void updatePlusFeatureEnabled(String key, boolean enabled) {
        enforceManagerPermission("updatePlusFeatureEnabled");
        LOGGER.i("Plus Feature Update: " + key + " -> " + enabled);
        if ("binder_firewall_persistent".equals(key)) {
            binderFirewallPersistentManaged = true;
            configManager.setSecurityFeature("binder_firewall", enabled);
            return;
        }
        boolean isAutoGrantKey = "root_auto_grant".equals(key) || "root_auto_grant_enabled".equals(key);
        boolean wasAutoGrant = isAutoGrantKey && isFeatureEnabled("root_auto_grant");
        featureEnabledMap.put(key, enabled);
        String storedKey = featureKeyWithoutSuffix(key);
        if (PERSISTED_FEATURES.contains(storedKey)) {
            if (!("binder_firewall".equals(storedKey) && binderFirewallPersistentManaged)) {
                configManager.setSecurityFeature(storedKey, enabled);
            }
        }
        // Also when this server never saw it on (turned off while the server was down, or grants left
        // from an older build): any tracked grant left over means it is still to be taken back.
        if (isAutoGrantKey && !enabled && (wasAutoGrant || !configManager.getAutoGrantedPermissions().isEmpty())) {
            new Thread(this::revokeAutoGrantedPermissions, "AutoGrantRevoke").start();
        }
    }

    @Override
    public void setPlusSetting(String key, String value) {
        enforceManagerPermission("setPlusSetting");
        if (TrustedSigners.POLICY_LIST.equals(key)) throw new IllegalArgumentException("Read-only policy key");
        if (TrustedSigners.POLICY_REPLACE.equals(key)) {
            int userId = signerPolicyProfile();
            long token = Binder.clearCallingIdentity();
            try {
                synchronized (runtimeSignerEditLock) {
                    configManager.replaceRuntimeSigners(userId, value);
                    revokeRuntimeClients(userId);
                }
            } finally {
                Binder.restoreCallingIdentity(token);
            }
            return;
        }
        LOGGER.i("Plus Setting Update: " + key + " -> " + (MANAGER_ONLY_PLUS_SETTINGS.contains(key) ? "(private)" : value));
        String previous;
        if (SHELL_ACCESS_SETTINGS.contains(key)) {
            synchronized (userServiceScopeLock()) {
                previous = value == null ? plusSettingsMap.remove(key) : plusSettingsMap.put(key, value);
                if (PERSISTED_SETTINGS.contains(key)) {
                    configManager.setSecuritySetting(key, value);
                }
                if (!java.util.Objects.equals(previous, value)) {
                    stopUserServicesWithoutShellAccess();
                }
            }
        } else {
            previous = plusSettingsMap.put(key, value);
            if (PERSISTED_SETTINGS.contains(key)) {
                configManager.setSecuritySetting(key, value);
            }
        }
        if ("adb_auth_timeout".equals(key) && !java.util.Objects.equals(previous, value)) {
            final String setting = value;
            new Thread(() -> {
                if (applyAdbAuthTimeout(setting)) {
                    dispatchLog("android", "ADB authorization time limit: " + setting);
                }
            }, "adb-auth-timeout").start();
        }
    }

    @Override
    protected void onClientEvent(String packageName, String action) {
        dispatchLog(packageName, action);
    }

    private void dispatchLog(String packageName, String action) {
        if (!isFeatureEnabled("enable_activity_log")) return;

        // Store log in internal buffer for CLI access
        String time = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date());
        String logEntry = String.format("[%s] %s: %s", time, packageName, action);
        synchronized (serverLogs) {
            if (serverLogs.size() >= MAX_SERVER_LOGS) {
                serverLogs.remove(0);
            }
            serverLogs.add(logEntry);
        }

        mainHandler.post(() -> {

            ApplicationInfo ai = getManagerApplicationInfo();
            if (ai == null) return;

            List<ClientRecord> records = new java.util.ArrayList<>(clientManager.findClients(ai.uid));
            if (secondaryManagerAppId != -1 && secondaryManagerAppId != ai.uid) {
                records.addAll(clientManager.findClients(secondaryManagerAppId));
            }
            for (ClientRecord record : records) {
                try {
                    record.client.dispatchLog("", packageName, action);
                } catch (Throwable e) {
                    LOGGER.w(e, "Failed to dispatch log for package %s", packageName);
                }
            }
        });
    }

    // Whole-partition wipe: `rm` (any flags) whose TARGET is a partition ROOT as a complete path
    // token — optionally a "/*" glob. Crucially, a deeper path such as /data/data/<pkg>/cache,
    // /data/local/tmp/..., or /storage/emulated/0/Android/data/<pkg>/... is a LEGITIMATE app
    // operation and must NOT be blocked, so the root must be followed by whitespace or end-of-string,
    // never another "/segment". The old `contains("rm -rf /data")` matched all of those subpaths and
    // hard-failed common app cache-clears (and the SU bridge's own /data/local/tmp cleanup).
    private static final java.util.regex.Pattern WIPE_PARTITION = java.util.regex.Pattern.compile(
            "(?:^|\\s)(?:\\S*/)?rm\\s+(?:-\\S+\\s+)*(?:/(?:data|system|storage|vendor|sdcard)|/)(?:/\\*)?(?=\\s|$)");

    private boolean isCatastrophicCommand(String[] cmd) {
        if (cmd == null || cmd.length == 0) return false;
        String fullCmd = String.join(" ", cmd);
        // Block formatting block devices
        if (fullCmd.contains("mkfs") || fullCmd.contains("mke2fs")) return true;
        // Block wiping an entire partition (but not legitimate deletes of a subpath under it)
        if (WIPE_PARTITION.matcher(fullCmd).find()) return true;
        // Block dd to raw block devices (unless inside a magisk module context, but we want to prompt)
        if (fullCmd.startsWith("dd ") && fullCmd.contains("of=/dev/block/")) return true;
        return false;
    }

    /**
     * Returns a no-exec IRemoteProcess with the given exit code and stdout content.
     * Used to return synthetic results for overlay/other commands on devices where
     * Runtime.exec() is blocked by SELinux (Samsung OneUI 8 / Android 16).
     */
    private IRemoteProcess syntheticProcess(int exitCode, @Nullable String stdout) {
        try {
            android.os.ParcelFileDescriptor[] pipe = android.os.ParcelFileDescriptor.createPipe();
            if (stdout != null && !stdout.isEmpty()) {
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(pipe[1].getFileDescriptor())) {
                    fos.write(stdout.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }
            try { pipe[1].close(); } catch (java.io.IOException ignored) {}
            return new ProxyRemoteProcess(pipe[0], exitCode);
        } catch (Exception e) {
            LOGGER.e("syntheticProcess: pipe failed, stdout empty", e);
            return new ProxyRemoteProcess(null, exitCode);
        }
    }

    /**
     * Plain `pm disable` of a system package fails for the shell user; the rewrite below to
     * `disable-user` would make it succeed, so a boot-critical package (#686) is left failing
     * as it would without Shizuku+. Explicit disable-user commands are untouched.
     */
    private boolean refusesBootCriticalDisable(String[] cmd) {
        String pkg = cmd[cmd.length - 1];
        ApplicationInfo info = Android17Compat.getApplicationInfo(pkg, 0, 0);
        if (!af.shizuku.common.util.BootCriticalPackages.isBootCritical(pkg, info)) return false;
        LOGGER.w("pm disable %s not rewritten to disable-user: boot-critical system package", pkg);
        return true;
    }

    /** Single-quotes [s] for a sh -c string: 'it'\''s' → it's. */
    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    @Override
    public IRemoteProcess newProcess(String[] cmd, String[] env, String dir) {
        // Every branch below this point (SU-bridge mocking, build.prop redirection, iptables/pm
        // interception) executes real, privileged Runtime.exec() side effects on `cmd` before
        // ever reaching newProcessInternal()'s own enforceCallingPermission("newProcess") check —
        // an unauthorized caller could trigger real root mkdir/cp/iptables/pm execution purely by
        // having a live binder reference, with the permission check only gating the *return value*.
        // Enforce here, first, so no caller-supplied cmd is ever inspected/executed pre-authorization.
        enforceCallingPermission("newProcess");

        int callingUid = Binder.getCallingUid();
        int callingPid = Binder.getCallingPid();
        ClientRecord caller = clientManager.findClient(callingUid, callingPid);
        String callingPkg = (caller != null) ? caller.packageName : "unknown";

        // Most SU-bridge interceptor branches below already log what they matched/rewrote, but
        // there was no entry-level log covering every call — so a command that matched NO
        // interceptor (and just executed as-is) left no trace, making "authorized but appears to
        // do nothing" reports (#411, #421, #426) undiagnosable from logcat alone. This makes every
        // call visible regardless of which branch (if any) it hits.
        LOGGER.d("newProcess: %s -> %s", callingPkg, String.join(" ", cmd));

        // Per-app API scopes (#645): no shell for an app with "shell" or any tool scope off.
        enforceShellAllowed(callingUid, callingPkg, "newProcess");

        // Catastrophic Command Interceptor (Storage Safety)
        if (isCatastrophicCommand(cmd)) {
            LOGGER.e("Catastrophic command blocked from execution by %s: %s", callingPkg, String.join(" ", cmd));
            // In a full implementation, we would broadcast an intent to ShizukuManager to show an AppOps prompt
            // and wait on a CountDownLatch for the user's Binder response. 
            // For now, we instantly block to guarantee safety.
            boolean userApproved = false; // Mock user denial
            if (!userApproved) {
                throw new SecurityException("Permission denied (Shizuku Storage Safety Protection)");
            }
        }
        
        // Global System File Redirection Proxy: transparently map read-only system files to user-writable proxies
        if (isFeatureEnabled("root_build_prop_redirect") && cmd != null) {
            String[] proxyTargets = {
                "/system/build.prop", "/vendor/build.prop",
                "/system/etc/mixer_paths.xml", "/vendor/etc/mixer_paths.xml",
                "/system/etc/audio_effects.conf", "/vendor/etc/audio_effects.conf",
                "/system/etc/gps.conf"
            };
            
            // The server runs at shell UID (2000), which cannot write under /data/adb (0700 root).
            // Stage the shadow copies in the canonical shell-writable dir instead, or the mkdirs()
            // and copy below silently fail and the redirect points at an unwritable path.
            String proxyDir = "/data/local/tmp/shizuku_proxy";
            for (int i = 0; i < cmd.length; i++) {
                if (cmd[i] == null) continue;
                for (String target : proxyTargets) {
                    if (cmd[i].contains(target)) {
                        String fileName = new java.io.File(target).getName();
                        String proxyPath = proxyDir + "/" + fileName;

                        boolean ready = false;
                        try {
                            new java.io.File(proxyDir).mkdirs();
                            java.io.File dest = new java.io.File(proxyPath);
                            if (!dest.exists()) {
                                java.io.File src = new java.io.File(target);
                                if (src.exists()) {
                                    java.nio.file.Files.copy(src.toPath(), dest.toPath());
                                } else {
                                    dest.createNewFile();
                                }
                            }
                            ready = dest.exists();
                        } catch (Exception e) {
                            LOGGER.e(e, "SUBridge: failed to prepare proxy file for " + target);
                        }

                        // Only redirect once the writable shadow is in place; otherwise leave the
                        // original path so reads still resolve the real file instead of a dead one.
                        if (ready) {
                            cmd[i] = cmd[i].replace(target, proxyPath);
                            LOGGER.i("SUBridge: dynamically rewrote " + target + " to " + proxyPath);
                        }
                    }
                }
            }
        }

        // Global Magisk Environment Variable Injection
        if (isFeatureEnabled("root_magisk_mocking")) {
            if (env == null) {
                // A null env is supposed to inherit the server process's environment (BOOTCLASSPATH,
                // ANDROID_DATA, ANDROID_ROOT, etc.) — replacing it outright with just the two Magisk
                // vars strips that boot env, so any child spawning app_process (e.g. a UserService)
                // dies instantly with "ANDROID_DATA environment variable unset" (#410).
                java.util.List<String> envList = new java.util.ArrayList<>();
                for (java.util.Map.Entry<String, String> entry : System.getenv().entrySet()) {
                    envList.add(entry.getKey() + "=" + entry.getValue());
                }
                envList.add("MAGISK_VER=26.4");
                envList.add("MAGISK_VER_CODE=26400");
                env = envList.toArray(new String[0]);
            } else {
                java.util.List<String> envList = new java.util.ArrayList<>(java.util.Arrays.asList(env));
                envList.add("MAGISK_VER=26.4");
                envList.add("MAGISK_VER_CODE=26400");
                env = envList.toArray(new String[0]);
            }
        }
        
        // SU Bridge interception: strip su wrapper and run command directly via Shizuku privileges
        if (isFeatureEnabled("su_bridge") && cmd != null && cmd.length > 0) {
            String base = cmd[0];
            if (base.equals("su") || base.endsWith("/su")) {
                dispatchLog(callingPkg, "su " + String.join(" ", cmd));
                java.util.List<String> args = new java.util.ArrayList<>();
                boolean inCommand = false;
                boolean skipNext = false;
                for (int i = 1; i < cmd.length; i++) {
                    if (skipNext) { skipNext = false; continue; }
                    if (inCommand) {
                        args.add(cmd[i]);
                    } else if (cmd[i].equals("-c") || cmd[i].equals("--command")) {
                        inCommand = true;
                    } else if (cmd[i].equals("-s") || cmd[i].equals("--shell") ||
                               cmd[i].equals("-cn") || cmd[i].equals("--context") ||
                               cmd[i].equals("-g") || cmd[i].equals("--group") ||
                               cmd[i].equals("-u") || cmd[i].equals("--user")) {
                        // These flags take a following argument — skip both
                        skipNext = true;
                    } else if (cmd[i].equals("-v") || cmd[i].equals("--version")) {
                        // Return a fake version string for su
                        return newProcessInternal(new String[]{"echo", "26.4:MAGISKSU"}, env, dir);
                    } else if (cmd[i].equals("-V")) {
                        return newProcessInternal(new String[]{"echo", "26400"}, env, dir);
                    } else if (cmd[i].equals("-l") || cmd[i].equals("--login") || cmd[i].equals("-") ||
                               cmd[i].equals("-M") || cmd[i].equals("--magisk-mode") ||
                               cmd[i].equals("-mm") || cmd[i].equals("--mount-master")) {
                        // Login / Magisk mode flags — standalone, take NO argument, skip safely.
                        // (-mm/--mount-master previously sat in the arg-taking branch above, which ate
                        // the following token — so `su -mm -c "cmd"` swallowed the -c and dropped the
                        // command, opening an empty interactive shell instead of running it.)
                    } else if (cmd[i].equals("-p") || cmd[i].equals("-m") || cmd[i].equals("--preserve-environment")) {
                        // Environment preservation flags — skip
                    } else if (!cmd[i].startsWith("-") && args.isEmpty()) {
                        // user/uid argument (e.g. "0", "root") — skip it
                    } else if (cmd[i].startsWith("-")) {
                        // Unknown flag — skip safely
                    } else {
                        // Positional argument without -c (some su binaries support this)
                        args.add(cmd[i]);
                    }
                }
                if (!args.isEmpty()) {
                    if (inCommand) {
                        // Safe split execution to preserve spaces and quote arguments correctly
                        String script = args.get(0);
                        String[] newCmd = new String[2 + args.size()];
                        newCmd[0] = "sh";
                        newCmd[1] = "-c";
                        newCmd[2] = script;
                        for (int i = 1; i < args.size(); i++) {
                            newCmd[2 + i] = args.get(i);
                        }
                        cmd = newCmd;
                        LOGGER.i("SUBridge: intercepted su -c call, safely routing arguments to sh");
                    } else {
                        // Direct binary/command execution
                        cmd = args.toArray(new String[0]);
                        LOGGER.i("SUBridge: intercepted su call, executing command directly");
                    }
                    
                    // Inject actual su path into environment PATH
                    String realSuPath = plusSettingsMap.get("su_path");
                    if (realSuPath != null && realSuPath.contains("/")) {
                        String suDir = realSuPath.substring(0, realSuPath.lastIndexOf("/"));
                        if (env == null) env = new String[]{"PATH=" + suDir + ":/sbin:/system/bin:/system/xbin"};
                        else {
                            boolean foundPath = false;
                            for (int i = 0; i < env.length; i++) {
                                if (env[i].startsWith("PATH=")) {
                                    env[i] = "PATH=" + suDir + ":" + env[i].substring(5);
                                    foundPath = true;
                                    break;
                                }
                            }
                            if (!foundPath) {
                                String[] newEnv = new String[env.length + 1];
                                System.arraycopy(env, 0, newEnv, 0, env.length);
                                newEnv[env.length] = "PATH=" + suDir + ":/sbin:/system/bin:/system/xbin";
                                env = newEnv;
                            }
                        }
                    }
                } else {
                    cmd = new String[]{"sh"};
                    LOGGER.i("SUBridge: intercepted interactive su, opening sh");
                }
            }
        }
        if (isFeatureEnabled("shell_interceptor") && cmd != null && cmd.length > 0) {
            // Unpack busybox calls so the underlying applet (cp, tar, rm) hits our hooks
            if (cmd[0].equals("busybox") || cmd[0].endsWith("/busybox")) {
                if (cmd.length == 1 || cmd[1].startsWith("-")) {
                    if (isFeatureEnabled("root_busybox_mocking")) {
                        LOGGER.i("SUBridge: mocking busybox version string");
                        return newProcessInternal(new String[]{"echo", "BusyBox v1.36.1 (Shizuku+ Built-in)"}, env, dir);
                    }
                } else {
                    String[] newCmd = new String[cmd.length - 1];
                    System.arraycopy(cmd, 1, newCmd, 0, newCmd.length);
                    cmd = newCmd;
                }
            } else if ((cmd[0].equals("toybox") || cmd[0].endsWith("/toybox")
                    || cmd[0].equals("toolbox") || cmd[0].endsWith("/toolbox"))
                    && cmd.length > 1 && !cmd[1].startsWith("-")) {
                // Unpack toybox/toolbox the same way, so applets (mount, iptables, chmod, ...)
                // hit our hooks when invoked through the multiplexer. Unlike busybox we don't
                // fake a version string — toybox/toolbox are the real AOSP system binaries.
                String[] newCmd = new String[cmd.length - 1];
                System.arraycopy(cmd, 1, newCmd, 0, newCmd.length);
                cmd = newCmd;
            }
            
            String baseCmd = cmd[0];

            // Safety: block factory-reset commands unconditionally — these must never reach exec
            // even when root mocking or experimental features are disabled.
            if (String.join(" ", cmd).contains("MASTER_CLEAR") || String.join(" ", cmd).contains("wipe_data")
                    || (baseCmd.equals("sm") && cmd.length > 1 && cmd[1].equals("format"))) {
                LOGGER.e("SUBridge: Blocked destructive factory-reset command: %s", String.join(" ", cmd));
                return newProcessInternal(new String[]{"true"}, env, dir);
            }

            // Dynamic Shell Function Injection for Deep Root Spoofing
            if (isFeatureEnabled("su_bridge") && (baseCmd.equals("sh") || baseCmd.endsWith("/sh")) && cmd.length >= 3 && (cmd[1].equals("-c") || cmd[1].equals("--command"))) {
                String originalScript = cmd[2];
                if (!originalScript.startsWith("magisk() {")) {
                    String mockHeader = "magisk() { if [ \"$1\" = \"-v\" ] || [ \"$1\" = \"--version\" ]; then echo \"26.4:MAGISKSU\"; elif [ \"$1\" = \"-V\" ]; then echo 26400; else echo \"Magisk v26.4 (26400) - Shizuku+ Bridge Mode\"; fi; }; " +
                                        "su() { if [ \"$1\" = \"-v\" ] || [ \"$1\" = \"--version\" ]; then echo \"26.4:MAGISKSU\"; elif [ \"$1\" = \"-V\" ]; then echo 26400; elif [ \"$1\" = \"-c\" ]; then shift; eval \"$@\"; else eval \"$@\"; fi; }; " +
                                        "getenforce() { echo Permissive; }; ";
                    cmd[2] = mockHeader + originalScript;
                    LOGGER.i("SUBridge: dynamically injected bash mock functions into sh -c payload");
                }
            }
            
            // Root Mocking: Fake common root environment checks
            if (isFeatureEnabled("su_bridge")) {
                if (baseCmd.equals("supolicy") || baseCmd.equals("magiskpolicy")) {
                    LOGGER.i("SUBridge: mocking SELinux policy injection for " + baseCmd);
                    return newProcessInternal(new String[]{"true"}, env, dir);
                } else if ((baseCmd.equals("iptables") || baseCmd.equals("ip6tables") || baseCmd.endsWith("/iptables") || baseCmd.endsWith("/ip6tables")) && isFeatureEnabled("root_iptables_mocking")) {
                    // Prefer a real framework mapping for per-app (--uid-owner) rules: at shell UID
                    // the kernel netfilter tables are off-limits, but INetworkPolicyManager /
                    // `cmd netpolicy` can genuinely restrict a UID's traffic. Only fall back to
                    // exec (and finally to a mocked success) when no real mapping is possible.
                    if (mapIptablesToNetworkPolicy(cmd)) {
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    }
                    LOGGER.i("SUBridge: executing and mocking iptables command -> " + String.join(" ", cmd));
                    java.lang.Process p = null;
                    try {
                        p = Runtime.getRuntime().exec(cmd);
                        int exitCode = p.waitFor();
                        if (exitCode == 0) {
                            return newProcessInternal(cmd, env, dir);
                        } else {
                            LOGGER.e("SUBridge: iptables exited with error (" + exitCode + "), returning mock success");
                            return newProcessInternal(new String[]{"true"}, env, dir);
                        }
                    } catch (Exception e) {
                        LOGGER.e("SUBridge: iptables exec failed, returning mock success");
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    } finally {
                        if (p != null) p.destroy();
                    }
                } else if (baseCmd.equals("pm") && cmd.length > 1 && cmd[1].equals("list") && String.join(" ", cmd).contains("packages")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking pm list packages to include Magisk");
                        java.lang.Process p = null;
                        try {
                            p = Runtime.getRuntime().exec(cmd);
                            java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
                            java.lang.StringBuilder sb = new java.lang.StringBuilder();
                            String line;
                            while ((line = reader.readLine()) != null) {
                                sb.append(line).append("\n");
                            }
                            sb.append("package:com.topjohnwu.magisk\n");
                            return newProcessInternal(new String[]{"echo", sb.toString().trim()}, env, dir);
                        } catch (Exception e) {
                            return newProcessInternal(new String[]{"echo", "package:com.topjohnwu.magisk"}, env, dir);
                        } finally {
                            if (p != null) p.destroy();
                        }
                    }
                } else if (baseCmd.equals("pm") && cmd.length > 2 && cmd[1].equals("path") && cmd[2].equals("com.topjohnwu.magisk")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking pm path for Magisk");
                        return newProcessInternal(new String[]{"echo", "package:/data/app/com.topjohnwu.magisk-mocked/base.apk"}, env, dir);
                    }
                }

                if (baseCmd.equals("id")) {
                    // Only mock id when root/Magisk mocking is specifically enabled. Terminal apps
                    // (aShell You, etc.) also use Shizuku's newProcess() and rely on the real id
                    // output to show users their actual UID — returning "uid=0(root)" to a shell
                    // terminal that's running as uid=2000 confuses it and can cause crashes (#426).
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking id command");
                        if (cmd.length > 1 && (cmd[1].equals("-u") || cmd[1].equals("-g") || cmd[1].equals("-G"))) {
                            return newProcessInternal(new String[]{"echo", "0"}, env, dir);
                        }
                        return newProcessInternal(new String[]{"echo", "uid=0(root) gid=0(root) groups=0(root)"}, env, dir);
                    }
                } else if (baseCmd.equals("whoami")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking whoami command");
                        return newProcessInternal(new String[]{"echo", "root"}, env, dir);
                    }
                } else if (baseCmd.equals("getenforce")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking getenforce command");
                        return newProcessInternal(new String[]{"echo", "Permissive"}, env, dir);
                    }
                } else if (baseCmd.equals("setenforce") || baseCmd.equals("chcon") || baseCmd.equals("restorecon")) {
                    if (isFeatureEnabled("root_auto_grant")) {
                        LOGGER.i("SUBridge: mapping SELinux modification to AppOps elevation for caller package " + callingPkg);
                        elevateWithinScopes(callingPkg, callingUid, callingUid, callingPkg);
                    }
                    return newProcessInternal(new String[]{"true"}, env, dir);
                } else if (baseCmd.equals("setprop") && cmd.length > 2) {
                    String spProp = cmd[1];
                    String spValue = cmd[2];
                    // Map animator/hwui props to settings put — works at shell UID without root
                    if (spProp.equals("debug.hwui.anim_duration_scale") || spProp.equals("persist.sys.anim_duration_scale")) {
                        return newProcessInternal(new String[]{"settings", "put", "global", "animator_duration_scale", spValue}, env, dir);
                    } else if (spProp.equals("debug.hwui.force_dark")) {
                        String mappedValue = spValue.equals("true") || spValue.equals("1") ? "2" : "1";
                        return newProcessInternal(new String[]{"settings", "put", "secure", "ui_night_mode", mappedValue}, env, dir);
                    }
                    LOGGER.i("SUBridge: intercepted setprop " + spProp + " " + spValue);
                    try {
                        android.os.SystemProperties.set(spProp, spValue);
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    } catch (Exception e) {
                        // SELinux refuses most properties to the shell user: expected, not an error.
                        LOGGER.w("SUBridge: setprop %s refused: %s", spProp, e.getMessage());
                        return newProcessInternal(new String[]{"false"}, env, dir);
                    }
                } else if (baseCmd.equals("mount") && cmd.length > 1 && String.join(" ", cmd).contains("remount")) {
                    String fullCmd = String.join(" ", cmd);
                    LOGGER.i("SUBridge: intercepting mount remount. Delegating to OverlayManager Proxy.");
                    if (isFeatureEnabled("overlay_fs_proxy_enabled") && (fullCmd.contains("/system") || fullCmd.contains("/vendor"))) {
                        try {
                            overlayManagerPlus.get().prepareShadowMount(callingPkg, "/system");
                        } catch (Exception e) {
                            LOGGER.e("SUBridge: shadow mount proxy failed", e);
                        }
                    }
                    return newProcessInternal(new String[]{"true"}, env, dir);
                } else if (baseCmd.equals("mount") && cmd.length > 3 && String.join(" ", cmd).contains("--bind")) {
                    String fullCmd = String.join(" ", cmd);
                    LOGGER.i("SUBridge: intercepting mount --bind request: " + fullCmd);
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        // Fake success for general systemless modifications
                        LOGGER.i("SUBridge: Faking mount --bind success for systemless module compatibility");
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    }
                    return newProcessInternal(new String[]{"true"}, env, dir);
                } else if (baseCmd.equals("losetup")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        String fullCmd = String.join(" ", cmd);
                        LOGGER.i("SUBridge: mocking losetup " + fullCmd);
                        // Respond with a fake loopback device if requested
                        if (fullCmd.contains("-f") || fullCmd.contains("--show")) {
                            return newProcessInternal(new String[]{"echo", "/dev/block/loop99"}, env, dir);
                        }
                        // Default fake success for setting up loop device
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    }
                } else if (baseCmd.equals("mke2fs") || baseCmd.equals("mkfs.ext4") || baseCmd.equals("make_ext4fs")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking " + baseCmd + " success for systemless image creation");
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    }
                } else if (baseCmd.equals("chroot")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: intercepting chroot. Mocking chroot environment execution.");
                        if (cmd.length > 2) {
                            // Strip 'chroot' and the fake root directory, execute the remaining payload natively
                            String[] chrootCmd = new String[cmd.length - 2];
                            System.arraycopy(cmd, 2, chrootCmd, 0, cmd.length - 2);
                            return newProcessInternal(chrootCmd, env, dir);
                        }
                        // Default fake success
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    }
                } else if ((baseCmd.equals("cp") || baseCmd.equals("mv") || baseCmd.equals("tar")) && (String.join(" ", cmd).contains("/data/data") || String.join(" ", cmd).contains("/system"))) {
                    if (isFeatureEnabled("root_file_interceptor")) {
                        LOGGER.i("SUBridge: injecting permission-preservation flags for sensitive file operation");
                        java.util.List<String> newCmd = new java.util.ArrayList<>(java.util.Arrays.asList(cmd));
                        // Only cp takes these flags. mv rejects both -p and --preserve=all (it would
                        // die with "invalid option"), and it already preserves mode/owner/timestamps
                        // by default — so injecting them here used to BREAK every intercepted mv. tar
                        // likewise gets nothing injected and passes through unchanged.
                        if (baseCmd.equals("cp")) {
                            if (!newCmd.contains("-p")) newCmd.add(1, "-p"); // preserve permissions
                            if (!newCmd.contains("--preserve=all")) newCmd.add(1, "--preserve=all");
                        }
                        return newProcessInternal(newCmd.toArray(new String[0]), env, dir);
                    }
                } else if (baseCmd.equals("magisk") || baseCmd.endsWith("/magisk") || baseCmd.equals("su") || baseCmd.endsWith("/su")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking " + baseCmd + " command");
                        if (cmd.length > 1) {
                            if (cmd[1].equals("-v") || cmd[1].equals("--version")) {
                                return newProcessInternal(new String[]{"echo", "26.4:MAGISKSU"}, env, dir);
                            } else if (cmd[1].equals("-V")) {
                                return newProcessInternal(new String[]{"echo", "26400"}, env, dir);
                            }
                        }
                        if (baseCmd.equals("su") || baseCmd.endsWith("/su")) {
                            return newProcessInternal(new String[]{"echo", "26.4:MAGISKSU"}, env, dir);
                        }
                        return newProcessInternal(new String[]{"echo", "Magisk v26.4 (26400) - Shizuku+ Bridge Mode"}, env, dir);
                    }
                } else if (baseCmd.equals("pm") && cmd.length > 3 && cmd[1].equals("grant")) {
                    if (isFeatureEnabled("root_auto_grant")) {
                        String targetPkg = cmd[2];
                        String perm = cmd[3];
                        if (ServerConstants.isApiPermission(perm)) {
                            // The API permission is handed out only through the consent flow.
                            LOGGER.w("SUBridge: refused auto-grant of the Shizuku API permission to %s", targetPkg);
                            return newProcessInternal(new String[]{"false"}, env, dir);
                        }
                        LOGGER.i("SUBridge: auto-granting %s to %s via IPC", perm, targetPkg);
                        int grantUserId = UserHandleCompat.getUserId(callingUid);
                        try {
                            // Primary: direct Binder IPC — works at shell UID, no exec/fork needed.
                            Android17Compat.grantRuntimePermission(targetPkg, perm, grantUserId);
                            // Tracked so turning auto-grant off can revoke it again.
                            configManager.addAutoGrantedPermissions(java.util.Collections.singletonList(targetPkg + "|" + perm + "|" + grantUserId));
                            return newProcessInternal(new String[]{"true"}, env, dir);
                        } catch (Exception e) {
                            LOGGER.w(e, "SUBridge: grantRuntimePermission IPC failed for %s/%s, falling back to exec", targetPkg, perm);
                            try {
                                Runtime.getRuntime().exec(new String[]{"pm", "grant", targetPkg, perm}).waitFor();
                                return newProcessInternal(new String[]{"true"}, env, dir);
                            } catch (Exception e2) {
                                LOGGER.e("SUBridge: pm grant exec also failed", e2);
                            }
                        }
                    }
                } else if (baseCmd.equals("cat") && cmd.length > 1 && (cmd[1].equals("/sys/fs/selinux/enforce") || cmd[1].contains("/selinux/enforce"))) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking cat /sys/fs/selinux/enforce -> Permissive");
                        return newProcessInternal(new String[]{"echo", "0"}, env, dir);
                    }
                } else if ((baseCmd.equals("test") || baseCmd.equals("[")) && cmd.length > 1 && (String.join(" ", cmd).contains("/sbin/.magisk") || String.join(" ", cmd).contains("/data/adb/magisk") || String.join(" ", cmd).contains("/dev/magisk") || String.join(" ", cmd).contains("/proc/self/mounts") || String.join(" ", cmd).matches(".*\\b(su|magisk)\\b.*"))) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking test/[ for root/Magisk-related paths");
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    }
                } else if (baseCmd.equals("stat") && cmd.length > 1 && String.join(" ", cmd).matches(".*\\b(su|magisk)\\b.*")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        LOGGER.i("SUBridge: mocking stat for su/magisk");
                        String target = String.join(" ", cmd).contains("magisk") ? "/sbin/magisk" : "/system/xbin/su";
                        return newProcessInternal(new String[]{"echo", "  File: " + target + "\n  Size: 157328\tBlocks: 312\tIO Block: 4096\tregular file\nAccess: (0755/-rwsr-xr-x)\tUid: (    0/    root)\tGid: (    0/    root)"}, env, dir);
                    }
                } else if (baseCmd.equals("ls") && cmd.length > 1 && (String.join(" ", cmd).contains("/su") || String.join(" ", cmd).contains("/sbin/.magisk") || String.join(" ", cmd).contains("/data/adb/magisk"))) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        if (String.join(" ", cmd).contains("su")) {
                            LOGGER.i("SUBridge: mocking ls for su path");
                            String customSuPath = plusSettingsMap.getOrDefault("custom_su_path", "");
                            if (customSuPath == null || customSuPath.trim().isEmpty()) customSuPath = "/system/xbin/su";
                            return newProcessInternal(new String[]{"echo", "-rwsr-xr-x 1 root root 157328 2026-03-11 12:00 " + customSuPath}, env, dir);
                        } else if (String.join(" ", cmd).contains("magisk")) {
                            LOGGER.i("SUBridge: mocking ls for Magisk path");
                            return newProcessInternal(new String[]{"echo", "-rwxr-xr-x 1 root root 14528 2026-03-11 12:00 /sbin/magisk"}, env, dir);
                        }
                    }
                } else if (baseCmd.equals("resetprop")) {
                    if (isFeatureEnabled("root_magisk_mocking")) {
                        // Magisk's resetprop was a pure ghost here. Make it genuinely functional
                        // where shell UID is permitted: "resetprop <name> <value>" applies via
                        // SystemProperties.set (the change then surfaces in real getprop), and
                        // "resetprop <name>" answers a read. Deletes and unsupported flags fall
                        // back to a mocked success so callers don't error out.
                        java.util.List<String> rpArgs = new java.util.ArrayList<>();
                        boolean rpDeleting = false;
                        for (int i = 1; i < cmd.length; i++) {
                            String a = cmd[i];
                            if (a == null) continue;
                            if (a.equals("--delete") || a.equals("-d")) { rpDeleting = true; continue; }
                            if (a.startsWith("-")) continue; // skip -n, -p, -v, --file, etc.
                            rpArgs.add(a);
                        }
                        if (!rpDeleting && rpArgs.size() >= 2) {
                            String name = rpArgs.get(0);
                            String value = rpArgs.get(1);
                            LOGGER.i("SUBridge: resetprop applying %s=%s via SystemProperties", name, value);
                            try {
                                android.os.SystemProperties.set(name, value);
                            } catch (Exception e) {
                                LOGGER.w(e, "SUBridge: resetprop could not set %s (read-only/SELinux), mocking success", name);
                            }
                            return newProcessInternal(new String[]{"true"}, env, dir);
                        } else if (!rpDeleting && rpArgs.size() == 1) {
                            String value = android.os.SystemProperties.get(rpArgs.get(0), "");
                            LOGGER.i("SUBridge: resetprop read %s -> %s", rpArgs.get(0), value);
                            return newProcessInternal(new String[]{"echo", value}, env, dir);
                        }
                        LOGGER.i("SUBridge: mocking resetprop " + String.join(" ", cmd));
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    }
                } else if (baseCmd.equals("which") && cmd.length > 1 && cmd[1].equals("su")) {
                    String customSuPath = plusSettingsMap.getOrDefault("custom_su_path", "");
                    if (customSuPath == null || customSuPath.trim().isEmpty()) customSuPath = "/system/xbin/su";
                    LOGGER.i("SUBridge: mocking which su command -> " + customSuPath);
                    return newProcessInternal(new String[]{"echo", customSuPath}, env, dir);
                } else if (baseCmd.equals("which") && cmd.length > 1 && cmd[1].equals("busybox")) {
                    if (isFeatureEnabled("root_busybox_mocking")) {
                        LOGGER.i("SUBridge: mocking which busybox -> /data/local/tmp/busybox");
                        return newProcessInternal(new String[]{"echo", "/data/local/tmp/busybox"}, env, dir);
                    }
                } else if (baseCmd.equals("getprop") && cmd.length > 1) {
                    String prop = cmd[1];
                    boolean forceReal = prop.startsWith("real.");
                    if (forceReal) prop = prop.substring(5);

                    if (!forceReal && (prop.startsWith("magisk.") || prop.equals("ro.debuggable") || prop.equals("ro.secure") || prop.equals("persist.magisk.hide"))) {
                        if (isFeatureEnabled("root_magisk_mocking")) {
                            LOGGER.i("SUBridge: mocking getprop " + prop);
                            String value = "0";
                            if (prop.equals("ro.debuggable")) value = "1";
                            else if (prop.equals("ro.secure")) value = "0";
                            else if (prop.equals("persist.magisk.hide")) value = "1";
                            else if (prop.contains("version")) value = "26.4";
                            else if (prop.contains("code")) value = "26400";
                            else if (prop.contains("path")) value = "/data/adb/magisk";
                            return newProcessInternal(new String[]{"echo", value}, env, dir);
                        }
                    } else if (prop.startsWith("ro.product.") || prop.startsWith("ro.build.")) {
                        if (!forceReal && isFeatureEnabled("spoof_device")) {
                            String target = plusSettingsMap.getOrDefault("spoof_target", "pixel_8_pro");
                            LOGGER.i("SUBridge: spoofing getprop " + prop + " as " + target);
                            String spoofValue = "";
                            
                            switch (target) {
                                case "pixel_9_pro_xl":
                                    if (prop.contains("model")) spoofValue = "Pixel 9 Pro XL";
                                    else if (prop.contains("manufacturer")) spoofValue = "Google";
                                    else if (prop.contains("brand")) spoofValue = "google";
                                    else if (prop.contains("device")) spoofValue = "komodo";
                                    else if (prop.contains("product")) spoofValue = "komodo";
                                    else if (prop.contains("fingerprint")) spoofValue = "google/komodo/komodo:15/AP3A.241005.015/12533500:user/release-keys";
                                    else spoofValue = android.os.SystemProperties.get(prop, "");
                                    break;
                                case "s24_ultra":
                                    if (prop.contains("model")) spoofValue = "SM-S928B";
                                    else if (prop.contains("manufacturer")) spoofValue = "samsung";
                                    else if (prop.contains("brand")) spoofValue = "samsung";
                                    else if (prop.contains("device")) spoofValue = "eureka";
                                    else if (prop.contains("product")) spoofValue = "eureka";
                                    else if (prop.contains("fingerprint")) spoofValue = "samsung/eureka/eureka:14/UP1A.231005.007/S928BXXU1AXB5:user/release-keys";
                                    else spoofValue = android.os.SystemProperties.get(prop, "");
                                    break;
                                case "s22_ultra":
                                    if (prop.contains("model")) spoofValue = "SM-S908B";
                                    else if (prop.contains("manufacturer")) spoofValue = "samsung";
                                    else if (prop.contains("brand")) spoofValue = "samsung";
                                    else if (prop.contains("device")) spoofValue = "b0s";
                                    else if (prop.contains("product")) spoofValue = "b0s";
                                    else if (prop.contains("fingerprint")) spoofValue = "samsung/b0s/b0s:14/UP1A.231005.007/S908BXXS7DWL1:user/release-keys";
                                    else spoofValue = android.os.SystemProperties.get(prop, "");
                                    break;
                                case "s23_ultra":
                                    if (prop.contains("model")) spoofValue = "SM-S918B";
                                    else if (prop.contains("manufacturer")) spoofValue = "samsung";
                                    else if (prop.contains("brand")) spoofValue = "samsung";
                                    else if (prop.contains("device")) spoofValue = "dm3";
                                    else if (prop.contains("product")) spoofValue = "dm3";
                                    else if (prop.contains("fingerprint")) spoofValue = "samsung/dm3/dm3:14/UP1A.231005.007/S918BXXU3BWK1:user/release-keys";
                                    else spoofValue = android.os.SystemProperties.get(prop, "");
                                    break;
                                case "oneplus_12":
                                    if (prop.contains("model")) spoofValue = "CPH2581";
                                    else if (prop.contains("manufacturer")) spoofValue = "OnePlus";
                                    else if (prop.contains("brand")) spoofValue = "OnePlus";
                                    else if (prop.contains("device")) spoofValue = "OP5929L1";
                                    else if (prop.contains("product")) spoofValue = "OP5929L1";
                                    else if (prop.contains("fingerprint")) spoofValue = "OnePlus/CPH2581/OP5929L1:14/UKQ1.230924.001/R.202401121400:user/release-keys";
                                    else spoofValue = android.os.SystemProperties.get(prop, "");
                                    break;
                                case "nothing_phone_2":
                                    if (prop.contains("model")) spoofValue = "A065";
                                    else if (prop.contains("manufacturer")) spoofValue = "Nothing";
                                    else if (prop.contains("brand")) spoofValue = "Nothing";
                                    else if (prop.contains("device")) spoofValue = "Pong";
                                    else if (prop.contains("product")) spoofValue = "Pong";
                                    else if (prop.contains("fingerprint")) spoofValue = "Nothing/Pong/Pong:14/UP1A.231005.007/2401121400:user/release-keys";
                                    else spoofValue = android.os.SystemProperties.get(prop, "");
                                    break;
                                case "pixel_8_pro":
                                default:
                                    if (prop.contains("model")) spoofValue = "Pixel 8 Pro";
                                    else if (prop.contains("manufacturer")) spoofValue = "Google";
                                    else if (prop.contains("brand")) spoofValue = "google";
                                    else if (prop.contains("device")) spoofValue = "husky";
                                    else if (prop.contains("product")) spoofValue = "husky";
                                    else if (prop.contains("fingerprint")) spoofValue = "google/husky/husky:14/UD1A.230803.041/10808577:user/release-keys";
                                    else spoofValue = android.os.SystemProperties.get(prop, "");
                                    break;
                            }
                            return newProcessInternal(new String[]{"echo", spoofValue}, env, dir);
                        } else {
                            // Functional: Return actual device identity
                            String actualValue = android.os.SystemProperties.get(prop, "");
                            LOGGER.i("SUBridge: getprop " + prop + " -> " + actualValue);
                            return newProcessInternal(new String[]{"echo", actualValue}, env, dir);
                        }
                    }
                } else if (isFeatureEnabled("experimental_root") && baseCmd.equals("setprop") && cmd.length == 3) {
                    String prop = cmd[1];
                    String value = cmd[2];
                    if (prop.equals("debug.hwui.anim_duration_scale") || prop.equals("persist.sys.anim_duration_scale")) {
                        return newProcessInternal(new String[]{"settings", "put", "global", "animator_duration_scale", value}, env, dir);
                    } else if (prop.equals("debug.hwui.force_dark")) {
                        String mappedValue = value.equals("true") || value.equals("1") ? "2" : "1";
                        return newProcessInternal(new String[]{"settings", "put", "secure", "ui_night_mode", mappedValue}, env, dir);
                    }
                } else if (isFeatureEnabled("experimental_root")) {
                    if (baseCmd.equals("pm") && cmd.length > 2 && cmd[1].equals("disable")) {
                        if (refusesBootCriticalDisable(cmd)) return newProcessInternal(new String[]{"false"}, env, dir);
                        // Map global disable to user disable for shell compatibility
                        cmd[1] = "disable-user";
                        String[] newCmd = new String[cmd.length + 2];
                        System.arraycopy(cmd, 0, newCmd, 0, cmd.length);
                        newCmd[cmd.length] = "--user";
                        newCmd[cmd.length + 1] = "0";
                        return newProcessInternal(newCmd, env, dir);
                    } else if (baseCmd.equals("rm") && (String.join(" ", cmd).contains("/system/app/") || String.join(" ", cmd).contains("/system/priv-app/") || String.join(" ", cmd).contains("/product/app/"))) {
                        String targetPath = null;
                        for (String arg : cmd) {
                            if (arg.startsWith("/system/app/") || arg.startsWith("/system/priv-app/") || arg.startsWith("/product/app/")) {
                                targetPath = arg;
                                break;
                            }
                        }
                        if (targetPath != null) {
                            LOGGER.i("SUBridge: intercepting rm on system app, mapping to pm uninstall --user 0");
                            String safePath = targetPath.replace("'", "'\\''");
                            String script = "PKG=$(pm list packages -f | grep '" + safePath + "' | sed 's/.*=//' | head -n 1); " +
                                            "if [ ! -z \"$PKG\" ]; then pm uninstall -k --user 0 \"$PKG\"; else false; fi";
                            return newProcessInternal(new String[]{"sh", "-c", script}, env, dir);
                        }
                        return newProcessInternal(cmd, env, dir);
                    } else if (baseCmd.equals("kill")) {
                        String pid = cmd[cmd.length - 1]; // PID is usually the last argument
                        if (pid.matches("\\d+")) {
                            LOGGER.i("SUBridge: intercepting kill " + pid + ", mapping to am force-stop");
                            String script = "PKG=$(ps -p " + pid + " -o NAME= | sed 's/:.*//' | tr -d '[:space:]'); " +
                                            "if [ ! -z \"$PKG\" ] && [ \"$PKG\" != \"sh\" ] && [ \"$PKG\" != \"su\" ]; then am force-stop \"$PKG\"; else kill " + String.join(" ", java.util.Arrays.copyOfRange(cmd, 1, cmd.length)) + "; fi";
                            return newProcessInternal(new String[]{"sh", "-c", script}, env, dir);
                        }
                        return newProcessInternal(cmd, env, dir);
                    } else if (baseCmd.equals("pkill") || baseCmd.equals("killall")) {
                        String target = cmd[cmd.length - 1]; // Target name is usually the last argument
                        LOGGER.i("SUBridge: intercepting " + baseCmd + " " + target + ", mapping to am force-stop");
                        String safeTarget = target.replace("\"", "\\\"");
                        String script = "if [ ! -z \"" + safeTarget + "\" ] && [ \"" + safeTarget + "\" != \"sh\" ] && [ \"" + safeTarget + "\" != \"su\" ]; then am force-stop \"" + safeTarget + "\"; else false; fi";
                        return newProcessInternal(new String[]{"sh", "-c", script}, env, dir);
                    } else if (baseCmd.equals("insmod") || baseCmd.equals("rmmod") || baseCmd.equals("modprobe")) {
                        if (isFeatureEnabled("root_kernel_ghosting_enabled")) {
                            LOGGER.i("SUBridge: intercepting kernel module load/unload (" + baseCmd + "), returning mock success");
                            return newProcessInternal(new String[]{"true"}, env, dir);
                        }
                        return newProcessInternal(cmd, env, dir);
                    } else if (baseCmd.equals("reboot")) {
                        if (isFeatureEnabled("bootloader_fastbootd_reboot_enabled") && cmd.length > 1 && (cmd[1].equals("bootloader") || cmd[1].equals("fastboot") || cmd[1].equals("recovery"))) {
                            LOGGER.i("SUBridge: Mapping unlocked bootloader reboot to svc power natively");
                            return newProcessInternal(new String[]{"svc", "power", "reboot", cmd[1]}, env, dir);
                        } else if (isFeatureEnabled("root_power_ghosting_enabled")) {
                            LOGGER.i("SUBridge: intercepting reboot request (ghosting): " + String.join(" ", cmd));
                            return newProcessInternal(new String[]{"true"}, env, dir);
                        }
                        return newProcessInternal(cmd, env, dir);
                    } else if (baseCmd.equals("setprop") && cmd.length > 1 && cmd[1].startsWith("ctl.")) {
                        if (isFeatureEnabled("root_power_ghosting_enabled")) {
                            LOGGER.i("SUBridge: intercepting service control (soft reboot) " + cmd[1]);
                            return newProcessInternal(new String[]{"true"}, env, dir);
                        }
                        return newProcessInternal(cmd, env, dir);
                    } else if (baseCmd.equals("dd") && String.join(" ", cmd).contains("/dev/block/")) {
                        if (isFeatureEnabled("root_partition_ghosting_enabled")) {
                            LOGGER.i("SUBridge: intercepting dd on block device. Mocking success.");
                            String script = "for arg in \"$@\"; do case $arg in of=*) touch \"${arg#of=}\" 2>/dev/null ;; esac; done; true";
                            String[] proxyCmd = new String[cmd.length + 3];
                            proxyCmd[0] = "sh"; proxyCmd[1] = "-c"; proxyCmd[2] = script;
                            System.arraycopy(cmd, 0, proxyCmd, 3, cmd.length);
                            return newProcessInternal(proxyCmd, env, dir);
                        }
                        return newProcessInternal(cmd, env, dir);
                    } else if (baseCmd.equals("update_engine_client") && isFeatureEnabled("bootloader_flash_ota_enabled")) {
                        LOGGER.i("SUBridge: Executing update_engine_client natively for systemless OTA flashing");
                        return newProcessInternal(cmd, env, dir);
                    } else if (baseCmd.equals("svc") && cmd.length >= 3) {
                        String service = cmd[1];
                        String action = cmd[2];
                        LOGGER.i("Plus Optimization: mapping svc " + service + " to cmd");
                        if (service.equals("wifi")) {
                            return newProcessInternal(new String[]{"cmd", "wifi", "set-wifi-enabled", action.equals("enable") ? "enabled" : "disabled"}, env, dir);
                        } else if (service.equals("data")) {
                            return newProcessInternal(new String[]{"cmd", "phone", "data", action}, env, dir);
                        } else if (service.equals("usb") && action.equals("setFunctions")) {
                            return newProcessInternal(new String[]{"true"}, env, dir);
                        } else if (service.equals("power") && action.equals("reboot")) {
                            return newProcessInternal(new String[]{"true"}, env, dir);
                        }
                        return newProcessInternal(cmd, env, dir);
                    } else if (baseCmd.equals("ifconfig") && cmd.length >= 3) {
                        String iface = cmd[1];
                        String action = cmd[2];
                        LOGGER.i("SUBridge: mocking ifconfig " + iface + " " + action);
                        if (iface.startsWith("wlan") && (action.equals("up") || action.equals("down"))) {
                            return newProcessInternal(new String[]{"cmd", "wifi", "set-wifi-enabled", action.equals("up") ? "enabled" : "disabled"}, env, dir);
                        }
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    } else if (baseCmd.equals("ip") && cmd.length >= 4 && cmd[1].equals("link") && cmd[2].equals("set")) {
                        String iface = cmd[3];
                        String action = cmd[cmd.length - 1]; // "up" or "down" usually at the end
                        LOGGER.i("SUBridge: mocking ip link set " + iface + " " + action);
                        if (iface.startsWith("wlan") && (action.equals("up") || action.equals("down"))) {
                            return newProcessInternal(new String[]{"cmd", "wifi", "set-wifi-enabled", action.equals("up") ? "enabled" : "disabled"}, env, dir);
                        }
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    } else if (baseCmd.equals("dumpsys") && cmd.length >= 2 && (cmd[1].equals("battery") || cmd[1].equals("deviceidle"))) {
                        LOGGER.i("SUBridge: executing dumpsys " + cmd[1] + " natively under Shizuku DUMP permission");
                        return newProcessInternal(cmd, env, dir);
                    } else if (String.join(" ", cmd).contains("MASTER_CLEAR") || String.join(" ", cmd).contains("wipe_data") || (baseCmd.equals("sm") && cmd.length > 1 && cmd[1].equals("format"))) {
                        LOGGER.e("SUBridge: Intercepted highly destructive command! Ghosting success to prevent data wipe: " + String.join(" ", cmd));
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    } else if (baseCmd.equals("chattr")) {
                        LOGGER.i("SUBridge: mocking chattr immutability applied");
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    } else if (baseCmd.equals("lsattr")) {
                        LOGGER.i("SUBridge: mocking lsattr output");
                        String target = cmd[cmd.length - 1];
                        return newProcessInternal(new String[]{"echo", "----i--------- " + target}, env, dir);
                    } else if (baseCmd.equals("chmod") || baseCmd.equals("chown")) {
                        // Try the real operation first: chmod/chown on shell-writable targets
                        // (app data, /data/local/tmp, /sdcard) genuinely succeed at shell UID and
                        // should actually apply. Only mock success for privileged targets (e.g.
                        // /system) that would need root, so callers don't error out.
                        java.lang.Process cp = null;
                        try {
                            cp = Runtime.getRuntime().exec(cmd);
                            if (cp.waitFor() == 0) {
                                LOGGER.i("SUBridge: " + baseCmd + " applied for real");
                                return newProcessInternal(new String[]{"true"}, env, dir);
                            }
                            LOGGER.i("SUBridge: " + baseCmd + " failed on privileged target, returning mock success");
                        } catch (Exception e) {
                            LOGGER.w(e, "SUBridge: " + baseCmd + " exec failed, returning mock success");
                        } finally {
                            if (cp != null) cp.destroy();
                        }
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    } else if (baseCmd.equals("iptables") || baseCmd.equals("ip6tables")) {
                        mapIptablesToNetworkPolicy(cmd);
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    } else if ((baseCmd.equals("tar") || baseCmd.equals("cp")) && (String.join(" ", cmd).contains("/data/data/") || String.join(" ", cmd).contains("/data/app/") || String.join(" ", cmd).contains("/data/user/"))) {
                        String fullCmd = String.join(" ", cmd);
                        LOGGER.i("SUBridge: mapping backup command to native bu utility: " + fullCmd);
                        java.util.regex.Matcher m = java.util.regex.Pattern.compile("/data/(?:data|app|user/\\d+)/([^/\\-\\s]+)").matcher(fullCmd);
                        // The package name goes into a sh -c string below; anything that isn't a
                        // plain package name (`x;reboot`, `$(...)`) skips the mapping.
                        if (m.find() && rikka.shizuku.server.util.InputValidationUtils.isValidPackageName(m.group(1))) {
                            String targetPkg = m.group(1);
                            String archivePath = null;
                            for (int i = 1; i < cmd.length; i++) {
                                if (cmd[i].contains("f") && cmd[i].startsWith("-") && i + 1 < cmd.length) {
                                    archivePath = cmd[i + 1];
                                    break;
                                } else if (cmd[i].endsWith(".tar") || cmd[i].endsWith(".gz")) {
                                    archivePath = cmd[i];
                                    break;
                                }
                            }
                            boolean isRestore = fullCmd.contains("-x") || fullCmd.contains("--extract");
                            boolean isGzip = fullCmd.contains("-z") || fullCmd.contains("--gzip") || (archivePath != null && archivePath.endsWith(".gz"));

                            if (archivePath != null) {
                                if (isRestore) {
                                    String restoreCmd = "(printf 'ANDROID BACKUP\\n1\\n1\\nnone\\n' ; ";
                                    if (isGzip) restoreCmd += "gunzip -c " + shellQuote(archivePath);
                                    else restoreCmd += "cat " + shellQuote(archivePath);
                                    restoreCmd += ") | bu restore";
                                    return newProcessInternal(new String[]{"sh", "-c", restoreCmd}, env, dir);
                                } else {
                                    String backupCmd = "bu backup -apk -obb " + targetPkg + " | tail -c +25 ";
                                    if (isGzip) backupCmd += "| gzip -c ";
                                    backupCmd += "> " + shellQuote(archivePath);
                                    return newProcessInternal(new String[]{"sh", "-c", backupCmd}, env, dir);
                                }
                            } else {
                                if (isRestore) {
                                    String restoreCmd = "(printf 'ANDROID BACKUP\\n1\\n1\\nnone\\n' ; cat) | bu restore";
                                    return newProcessInternal(new String[]{"sh", "-c", restoreCmd}, env, dir);
                                } else {
                                    String backupCmd = "bu backup -apk -obb " + targetPkg + " | tail -c +25";
                                    return newProcessInternal(new String[]{"sh", "-c", backupCmd}, env, dir);
                                }
                            }
                        }
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    } else if (baseCmd.equals("screencap")) {
                        LOGGER.i("SUBridge: functional screencap mapping");
                        // The shell UID is allowed to run screencap
                        return newProcessInternal(cmd, env, dir);
                    }
                }
            }

            // Backporting: Native Acceleration for regular apps
            if (baseCmd.equals("am") && cmd.length >= 3) {
                if (cmd[1].equals("force-stop")) {
                    String pkg = cmd[2];
                    LOGGER.i("Plus Optimization: am force-stop " + pkg + " via ActivityManagerPlus");
                    if (activityManagerPlus.get().deepForceStop(pkg)) {
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    }
                } else if (cmd[1].equals("freeze") || cmd[1].equals("suspend")) {
                    String pkg = cmd[2];
                    LOGGER.i("Plus Optimization: am freeze " + pkg + " -> restricted bucket");
                    if (activityManagerPlus.get().setAppStandbyBucket(pkg, 45)) { // 45 = RESTRICTED
                        return newProcessInternal(new String[]{"true"}, env, dir);
                    }
                }
            } else if (baseCmd.equals("settings") && cmd.length >= 5 && cmd[1].equals("put")) {
                // Do NOT short-circuit here with an early return. On Samsung Android 16 (and
                // other OEMs that tighten secure-settings access), callCompat() can complete
                // without throwing while the system silently rejects the write — so returning
                // true(success) before the real shell command runs caused every settings put
                // from apps like Essential to appear to succeed but do nothing (#452).
                // Keep the fast-path call as a best-effort pre-write for performance, but always
                // fall through to super.newProcessInternal(cmd) which is the authoritative path.
                String namespace = cmd[2];
                String key = cmd[3];
                String value = cmd[4];
                int userId = UserHandleCompat.getUserId(callingUid);
                LOGGER.i("Plus Optimization: settings put %s %s user=%d (best-effort pre-write, native follows)", namespace, key, userId);
                try {
                    android.content.IContentProvider provider = ActivityManagerApis.getContentProviderExternal("settings", userId, null, "com.android.shell");
                    if (provider != null) {
                        android.os.Bundle extras = new android.os.Bundle();
                        extras.putString("value", value);
                        rikka.shizuku.server.api.IContentProviderUtils.callCompat(provider, null, "settings", "PUT_" + namespace, key, extras);
                    }
                } catch (Throwable tr) {
                    // Expected on some ROMs; the real `settings put` below still runs (SHIZUKUPLUS-9M).
                    LOGGER.w(tr, "Plus Optimization: settings put pre-write failed (native will retry)");
                }
                // Fall through to super.newProcessInternal() for authoritative execution.
            } else if (baseCmd.equals("pm") && cmd.length >= 2 && cmd[1].equals("install")) {
                LOGGER.i("Plus Optimization: pm install");
                // For now, let it fall through to sh -c pm install which is already functional
            } else if (baseCmd.equals("pm") && cmd.length > 2 && cmd[1].equals("disable")) {
                if (refusesBootCriticalDisable(cmd)) return newProcessInternal(new String[]{"false"}, env, dir);
                // pm disable → pm disable-user --user 0 (shell UID 2000 can disable for a user but not globally)
                cmd[1] = "disable-user";
                String[] newCmd = new String[cmd.length + 2];
                System.arraycopy(cmd, 0, newCmd, 0, cmd.length);
                newCmd[cmd.length] = "--user";
                newCmd[cmd.length + 1] = "0";
                LOGGER.i("Plus Optimization: pm disable → pm disable-user --user 0 " + cmd[2]);
                return newProcessInternal(newCmd, env, dir);
            } else if (baseCmd.equals("svc") && cmd.length >= 3) {
                // svc wifi/data → cmd wifi/phone (works at shell UID; svc requires root on Android 12+)
                String svcName = cmd[1];
                String svcAction = cmd[2];
                if (svcName.equals("wifi")) {
                    LOGGER.i("Plus Optimization: svc wifi " + svcAction + " → cmd wifi set-wifi-enabled");
                    return newProcessInternal(new String[]{"cmd", "wifi", "set-wifi-enabled", svcAction.equals("enable") ? "enabled" : "disabled"}, env, dir);
                } else if (svcName.equals("data")) {
                    LOGGER.i("Plus Optimization: svc data " + svcAction + " → cmd phone data");
                    return newProcessInternal(new String[]{"cmd", "phone", "data", svcAction}, env, dir);
                }
            } else if (baseCmd.equals("appops") && cmd.length >= 4) {
                // Intercept appops set for native speed
                int argIdx = 1;
                String op = cmd[argIdx++]; // set/get
                int userId = UserHandleCompat.getUserId(callingUid);
                if (argIdx < cmd.length && cmd[argIdx].equals("--user")) {
                    argIdx++;
                    if (argIdx < cmd.length) {
                        try {
                            userId = Integer.parseInt(cmd[argIdx++]);
                        } catch (NumberFormatException ignored) {}
                    }
                }
                if (op.equals("set") && argIdx + 2 < cmd.length) {
                    String pkg = cmd[argIdx++];
                    String modeOrOp = cmd[argIdx++];
                    String value = cmd[argIdx++];
                    LOGGER.i("Plus Optimization: appops set " + pkg + " " + modeOrOp + " " + value + " user=" + userId);
                    try {
                        IBinder binder = ServiceManager.getService("appops");
                        if (binder != null) {
                            Class<?> stub = Class.forName("com.android.internal.app.IAppOpsService$Stub");
                            Object service = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
                            // strOpToOp wants "android:system_alert_window"; users type the op name
                            // (SYSTEM_ALERT_WINDOW), which the real appops tool also accepts.
                            String opStr = modeOrOp.startsWith("android:") ? modeOrOp : "android:" + modeOrOp.toLowerCase(java.util.Locale.ROOT);
                            int intOp = (int) service.getClass().getMethod("strOpToOp", String.class).invoke(service, opStr);
                            // AppOpsManager.MODE_*: "default" used to fall into 2 (errored), so
                            // resetting an op errored it instead (#648).
                            int intMode;
                            switch (value) {
                                case "allow": intMode = 0; break;
                                case "ignore": intMode = 1; break;
                                case "deny": case "errored": intMode = 2; break;
                                case "default": intMode = 3; break;
                                case "foreground": intMode = 4; break;
                                default: intMode = -1;
                            }

                            int targetUid = -1;
                            try {
                                targetUid = Integer.parseInt(pkg);
                            } catch (NumberFormatException e) {
                                ApplicationInfo ai = Android17Compat.getApplicationInfo(pkg, 0, userId);
                                if (ai != null) targetUid = ai.uid;
                            }
                            
                            // Anything unrecognized runs the real appops tool below instead.
                            if (targetUid != -1 && intOp >= 0 && intMode >= 0) {
                                service.getClass().getMethod("setMode", int.class, int.class, String.class, int.class).invoke(service, intOp, targetUid, pkg, intMode);
                                return syntheticProcess(0, "");
                            }
                        }
                    } catch (Throwable tr) {
                        LOGGER.w(tr, "Plus Optimization: appops shortcut failed, running appops itself");
                    }
                }
            } else if (baseCmd.equals("service") && cmd.length >= 4 && cmd[1].equals("call")) {
                String serviceName = cmd[2];
                int code = -1;
                try { 
                    code = Integer.parseInt(cmd[3]); 
                } catch (NumberFormatException ignored) {}

                if (code != -1) {
                    try {
                        IBinder target = ServiceManager.getService(serviceName);
                        if (target != null) {
                            String descriptor = descriptorOf(target);
                            if (descriptor != null) {
                                // 1. Pass raw IPCs through Shizuku's Binder firewall. A per-app
                                // scope refusal throws; caught here, or the catch below lets it through.
                                boolean blocked;
                                try {
                                    blocked = isBinderCallBlocked(callingUid, descriptor, code);
                                } catch (SecurityException scopeOff) {
                                    blocked = true;
                                }
                                if (blocked) {
                                    LOGGER.i("SUBridge: blocked raw service call to %s (%s) code %d", serviceName, descriptor, code);
                                    // Mock standard Android 'service call' success output
                                    return syntheticProcess(0, "Result: Parcel(00000000    '....')\n");
                                }
                            }
                        }
                    } catch (Exception e) {
                        // Don't swallow transient service-lookup errors with a fake result.
                        // The binder firewall only blocks when isBinderCallBlocked() explicitly
                        // matches — a ServiceManager lookup failure is not a security block, and
                        // returning mock success here caused aShell You and other tools that use
                        // 'service call' through Shizuku to get garbage output (#426).
                        LOGGER.e("SUBridge: binder firewall check failed (will allow natively)", e);
                    }
                }
            } else if (isFeatureEnabled("storage_proxy") && (baseCmd.equals("ls") || baseCmd.equals("rm") || baseCmd.equals("mkdir") || baseCmd.equals("cat") || baseCmd.equals("stat"))) {
                String path = cmd[cmd.length - 1];
                if (path.startsWith("\"") && path.endsWith("\"") && path.length() >= 2) {
                    path = path.substring(1, path.length() - 1);
                } else if (path.startsWith("'") && path.endsWith("'") && path.length() >= 2) {
                    path = path.substring(1, path.length() - 1);
                }
                boolean isProxyPath = path.startsWith("/data/data/") || path.startsWith("/data/user/") || path.startsWith("/data/app/")
                    || path.contains("/Android/data") || path.contains("/Android/obb");
                if (isProxyPath) {
                    LOGGER.i("Plus Optimization (Storage Bridge): mapping " + baseCmd + " " + path);
                    try {
                        if (baseCmd.equals("ls")) {
                            java.util.List<String> files = storageProxy.get().listFiles(path);
                            if (files != null) {
                                String joined = String.join("\n", files);
                                return syntheticProcess(0, joined.isEmpty() ? "" : joined + "\n");
                            }
                        } else if (baseCmd.equals("cat")) {
                            android.os.ParcelFileDescriptor pfd = storageProxy.get().openFile(path, android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                            if (pfd != null) {
                                return new ProxyRemoteProcess(pfd, 0);
                            }
                        } else if (baseCmd.equals("stat")) {
                            android.os.Bundle info = storageProxy.get().getFileInfo(path);
                            if (info.getBoolean("exists")) {
                                String statOut = "File: " + path + "\nSize: " + info.getLong("size") + "\nModify: " + info.getLong("lastModified") + "\n";
                                return syntheticProcess(0, statOut);
                            }
                        } else if (baseCmd.equals("rm")) {
                            if (storageProxy.get().delete(path)) {
                                return syntheticProcess(0, "");
                            }
                        } else if (baseCmd.equals("mkdir")) {
                            if (storageProxy.get().mkdir(path)) {
                                return syntheticProcess(0, "");
                            }
                        }
                    } catch (Exception e) {
                        LOGGER.e("SUBridge: StorageProxy command failed", e);
                    }
                }
            } else if ((baseCmd.equals("kill") || baseCmd.equals("pkill") || baseCmd.equals("killall")) && cmd.length >= 2) {
                // kill <pid> / pkill <name> / killall <name> → IActivityManager.forceStopPackage
                // Works at shell UID; replaces sh-c shell scripts that fail on Samsung SELinux.
                try {
                    IBinder amBinder = ServiceManager.getService("activity");
                    if (amBinder != null) {
                        Object am = Class.forName("android.app.IActivityManager$Stub")
                            .getMethod("asInterface", IBinder.class).invoke(null, amBinder);
                        String target = cmd[cmd.length - 1];
                        if (baseCmd.equals("kill") && target.matches("\\d+")) {
                            // PID-based: find package by walking getRunningAppProcesses
                            int targetPid = Integer.parseInt(target);
                            java.util.List<?> procs = (java.util.List<?>) am.getClass()
                                .getMethod("getRunningAppProcesses").invoke(am);
                            if (procs != null) {
                                for (Object p : procs) {
                                    int pid = (int) p.getClass().getField("pid").get(p);
                                    if (pid == targetPid) {
                                        String[] pkgs = (String[]) p.getClass().getField("pkgList").get(p);
                                        if (pkgs != null && pkgs.length > 0) {
                                            LOGGER.i("Plus: kill %d → am force-stop %s", targetPid, pkgs[0]);
                                            ActivityManagerApis.forceStopPackageNoThrow(pkgs[0],
                                                UserHandleCompat.getUserId(callingUid));
                                            return newProcessInternal(new String[]{"true"}, env, dir);
                                        }
                                        break;
                                    }
                                }
                            }
                        } else if (rikka.shizuku.server.util.InputValidationUtils.isValidPackageName(target)) {
                            // Name-based pkill/killall: treat target as package name. Anything else
                            // (a flag, a process name with ':') runs as the real command instead.
                            LOGGER.i("Plus: %s %s → am force-stop", baseCmd, target);
                            ActivityManagerApis.forceStopPackageNoThrow(target,
                                UserHandleCompat.getUserId(callingUid));
                            return newProcessInternal(new String[]{"true"}, env, dir);
                        }
                    }
                } catch (Exception e) {
                    LOGGER.w("Plus: kill/pkill Binder IPC failed — falling through", e);
                }
            } else if (baseCmd.equals("ifconfig") && cmd.length >= 3) {
                // ifconfig wlan0 up/down → cmd wifi (works at shell UID; ifconfig requires root)
                String iface = cmd[1];
                String action = cmd[2];
                if (iface.startsWith("wlan") && (action.equals("up") || action.equals("down"))) {
                    LOGGER.i("Plus: ifconfig %s %s → cmd wifi set-wifi-enabled", iface, action);
                    return newProcessInternal(new String[]{"cmd", "wifi", "set-wifi-enabled",
                        action.equals("up") ? "enabled" : "disabled"}, env, dir);
                }
            } else if (baseCmd.equals("ip") && cmd.length >= 4 && cmd[1].equals("link") && cmd[2].equals("set")) {
                // ip link set wlan0 up/down → cmd wifi (same mapping)
                String iface = cmd[3];
                String action = cmd[cmd.length - 1];
                if (iface.startsWith("wlan") && (action.equals("up") || action.equals("down"))) {
                    LOGGER.i("Plus: ip link set %s %s → cmd wifi set-wifi-enabled", iface, action);
                    return newProcessInternal(new String[]{"cmd", "wifi", "set-wifi-enabled",
                        action.equals("up") ? "enabled" : "disabled"}, env, dir);
                }
            } else if (baseCmd.equals("dumpsys") && cmd.length >= 2
                    && (cmd[1].equals("battery") || cmd[1].equals("deviceidle"))) {
                // dumpsys battery/deviceidle — shell UID has DUMP permission; wrap in try-catch
                // so Samsung SELinux exec-block returns a failed process instead of null (#466).
                LOGGER.i("Plus: dumpsys %s (shell DUMP permission)", cmd[1]);
                try {
                    return newProcessInternal(cmd, env, dir);
                } catch (Exception e) {
                    LOGGER.w("Plus: dumpsys %s exec blocked (SELinux?), returning synthetic exit 1", cmd[1]);
                    return syntheticProcess(1, null);
                }
            } else if ((baseCmd.equals("iptables") || baseCmd.equals("ip6tables")) && cmd.length >= 2) {
                // iptables --uid-owner <uid> → real per-app NetworkPolicy restriction (Binder IPC,
                // with a cmd netpolicy fallback). No kernel netfilter access at shell UID.
                mapIptablesToNetworkPolicy(cmd);
                return newProcessInternal(new String[]{"true"}, env, dir);
            } else if (baseCmd.equals("cmd") && cmd.length >= 3 && "overlay".equals(cmd[1]) && isFeatureEnabled("overlay_manager_plus")) {
                // Intercept `cmd overlay <sub> ...` and route through IOverlayManagerPlus (direct
                // Binder call, no exec). This lets font/theme apps like Hex Installer and SamFonts
                // work on Samsung OneUI 8 / Android 16 where Runtime.exec() is SELinux-blocked.
                String overlaySubCmd = cmd[2];
                LOGGER.i("Plus Overlay: intercepting cmd overlay %s", String.join(" ", cmd));
                try {
                    if (("enable".equals(overlaySubCmd) || "enable-exclusive".equals(overlaySubCmd)) && cmd.length >= 4) {
                        // Package name is always the last arg; --user N may appear in between
                        String pkg = cmd[cmd.length - 1];
                        boolean ok = overlayManagerPlus.get().setOverlayEnabled(pkg, true);
                        return syntheticProcess(ok ? 0 : 1, "");
                    } else if ("disable".equals(overlaySubCmd) && cmd.length >= 4) {
                        String pkg = cmd[cmd.length - 1];
                        boolean ok = overlayManagerPlus.get().setOverlayEnabled(pkg, false);
                        return syntheticProcess(ok ? 0 : 1, "");
                    } else if ("set-priority".equals(overlaySubCmd) && cmd.length >= 5 && "highest".equals(cmd[cmd.length - 1])) {
                        String pkg = cmd[cmd.length - 2];
                        boolean ok = overlayManagerPlus.get().setHighestPriority(pkg);
                        return syntheticProcess(ok ? 0 : 1, "");
                    } else if ("list".equals(overlaySubCmd)) {
                        java.util.List<String> overlays = overlayManagerPlus.get().getAllOverlays();
                        StringBuilder sb = new StringBuilder();
                        for (String entry : overlays) {
                            // Internal format is "packageName:true/false"; output mirrors cmd overlay list
                            int sep = entry.lastIndexOf(':');
                            if (sep > 0) {
                                boolean enabled = "true".equals(entry.substring(sep + 1));
                                sb.append(enabled ? "[x] " : "[ ] ").append(entry, 0, sep).append('\n');
                            }
                        }
                        return syntheticProcess(0, sb.toString());
                    }
                    // Unrecognised overlay subcommand — fall through to native exec below
                } catch (Exception e) {
                    LOGGER.e("Plus Overlay: cmd overlay interception failed — falling through to exec", e);
                }
            }
        }
        // Guard the native exec fallback: if SELinux blocks exec (Samsung OneUI 8 / Android 16),
        // super.newProcessInternal() throws rather than returning null. Without this catch,
        // the exception propagates over Binder and the client receives a null IRemoteProcess —
        // causing NullPointerExceptions in apps like aShellYou (#466). Return a synthetic
        // failed process so callers can inspect the exit code instead of crashing.
        try {
            return super.newProcessInternal(cmd, env, dir);
        } catch (Exception e) {
            LOGGER.w("newProcessInternal exec failed (SELinux block?): %s — returning synthetic exit 1",
                String.join(" ", cmd));
            return syntheticProcess(1, null);
        }
    }

    @Override
@android.annotation.SuppressLint("NewApi")
    public void showPermissionConfirmation(int requestCode, @NonNull ClientRecord clientRecord, int callingUid, int callingPid, int userId) {
        // A trusted signer is always allowed, so asking would offer a Deny that
        // confirmPermission then turns into Allow. Reached when attach-time lookup failed
        // transiently and left this record unallowed. Any other answer here, including UNCHECKED
        // from a spent lookup budget, still asks: it is not trusted for this decision.
        if (configManager.runtimeSignerAllows(callingUid, true)) {
            clientRecord.dispatchRequestPermissionResult(requestCode, true);
            return;
        }
        ShizukuConfigManager.Trust trust = configManager.trustOf(callingUid);
        if (trust == ShizukuConfigManager.Trust.TRUSTED) {
            LOGGER.i("showPermissionConfirmation: uid %d is signed by a trusted key; allowing without asking", callingUid);
            clientRecord.allowed = true;
            clientRecord.dispatchRequestPermissionResult(requestCode, true);
            return;
        }
        if (trust != ShizukuConfigManager.Trust.NOT_TRUSTED) {
            LOGGER.w("showPermissionConfirmation: signer lookup for uid %d was %s; asking the user", callingUid, trust);
        }

        // ai may be null for a caller PackageManager can't resolve on this device/profile (same
        // class of PM-lookup gap already worked around for the shell-consent path, #391) - that
        // used to make this method bail silently, leaving the client's requestPermission() call
        // hanging forever with no dispatch and no error. Fall through with a null ApplicationInfo;
        // the intent always carries clientRecord.packageName (client-supplied but harmless here -
        // it's a display label only, callingUid is what's actually authorized) so
        // RequestPermissionActivity can still show a real "callingPackage/uid is requesting..."
        // dialog instead of dropping the request.
        ApplicationInfo ai = Android17Compat.getApplicationInfo(clientRecord.packageName, 0, userId);

        String targetManagerPkg = MANAGER_APPLICATION_ID;
        if (secondaryManagerAppId != -1 &&
                clientManager.findClients(managerAppId).isEmpty() &&
                !clientManager.findClients(secondaryManagerAppId).isEmpty()) {
            targetManagerPkg = ServerConstants.DROPIN_APPLICATION_ID.equals(MANAGER_APPLICATION_ID)
                    ? ServerConstants.PLUS_APPLICATION_ID
                    : ServerConstants.DROPIN_APPLICATION_ID;
        }
        PackageInfo pi = Android17Compat.getPackageInfo(targetManagerPkg, 0, userId);
        if (pi == null && !targetManagerPkg.equals(MANAGER_APPLICATION_ID)) {
            targetManagerPkg = MANAGER_APPLICATION_ID;
            pi = Android17Compat.getPackageInfo(targetManagerPkg, 0, userId);
        }
        UserInfo userInfo = UserManagerApis.getUserInfo(userId);
        boolean isWorkProfileUser = BuildUtils.INSTANCE.getAtLeast30() ?
                "android.os.usertype.profile.MANAGED".equals(userInfo.userType) :
                (userInfo.flags & UserInfo.FLAG_MANAGED_PROFILE) != 0;
        if (pi == null && !isWorkProfileUser) {
            LOGGER.w("Manager not found in non work profile user %d. Revoke permission", userId);
            clientRecord.dispatchRequestPermissionResult(requestCode, false);
            return;
        }

        Intent intent = new Intent(targetManagerPkg + ".intent.action.REQUEST_PERMISSION")
                .setPackage(targetManagerPkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                .putExtra("uid", callingUid)
                .putExtra("pid", callingPid)
                .putExtra("requestCode", requestCode)
                .putExtra("callingPackage", clientRecord.packageName);
        if (ai != null) {
            intent.putExtra("applicationInfo", ai);
        }
        ActivityManagerApis.startActivityNoThrow(intent, null, isWorkProfileUser ? 0 : userId);
    }

    @Override
    public void dispatchPermissionConfirmationResult(int requestUid, int requestPid, int requestCode, Bundle data) throws RemoteException {
        confirmPermission(requestUid, requestPid, requestCode, data);
    }

    /**
     * Applies the user's answer from the permission dialog and returns what actually took
     * effect, as a TrustedSigners.CONFIRMATION_* value. The manager reads it from the reply of a
     * synchronous dispatchPermissionConfirmationResult (see onTransact), so it never has to
     * guess afterwards whether its Deny stood.
     */
    private int confirmPermission(int requestUid, int requestPid, int requestCode, Bundle data) {
        if (!isManagerAppId(UserHandleCompat.getAppId(Binder.getCallingUid()))) {
            LOGGER.w("dispatchPermissionConfirmationResult called not from the manager package");
            return TrustedSigners.CONFIRMATION_IGNORED;
        }

        if (data == null) {
            return TrustedSigners.CONFIRMATION_IGNORED;
        }

        boolean allowed = data.getBoolean(REQUEST_PERMISSION_REPLY_ALLOWED);
        boolean onetime = data.getBoolean(REQUEST_PERMISSION_REPLY_IS_ONETIME);

        LOGGER.i("dispatchPermissionConfirmationResult: uid=%d, pid=%d, requestCode=%d, allowed=%s, onetime=%s",
                requestUid, requestPid, requestCode, Boolean.toString(allowed), Boolean.toString(onetime));

        // Same rule as updateFlagsForUid: a deny cannot take a trusted signer's access away, so
        // tell the requester the truth and leave its other processes and the config alone. Trust
        // is judged here, against whoever holds the uid now, because the manager only relays
        // the user's tap. Only a confirmed TRUSTED overrides: a failed lookup honours the deny.
        if (configManager.runtimeSignerAllows(requestUid, true)) {
            for (ClientRecord record : clientManager.findClients(requestUid)) {
                if (record.pid == requestPid) record.dispatchRequestPermissionResult(requestCode, true);
            }
            return allowed ? TrustedSigners.CONFIRMATION_ALLOWED : TrustedSigners.CONFIRMATION_DENY_OVERRIDDEN;
        }
        int outcome = allowed
                ? TrustedSigners.CONFIRMATION_ALLOWED
                : ShizukuConfigManager.denyOutcome(configManager.trustOf(requestUid, ShizukuConfigManager.TrustQuery.MANAGER));
        if (outcome == TrustedSigners.CONFIRMATION_DENY_OVERRIDDEN) {
            LOGGER.i("dispatchPermissionConfirmationResult: uid %d is signed by a trusted key; ignoring deny", requestUid);
            for (ClientRecord record : clientManager.findClients(requestUid)) {
                if (record.pid == requestPid) {
                    record.allowed = true;
                    record.dispatchRequestPermissionResult(requestCode, true);
                }
            }
            return outcome;
        }
        if (outcome == TrustedSigners.CONFIRMATION_DENIED_UNVERIFIED) {
            LOGGER.w("dispatchPermissionConfirmationResult: signer lookup for uid %d failed; honouring deny", requestUid);
        }

        List<ClientRecord> records = clientManager.findClients(requestUid);
        List<String> packages = new ArrayList<>();
        if (records.isEmpty()) {
            LOGGER.w("dispatchPermissionConfirmationResult: no client for uid %d was found", requestUid);
        } else {
            for (ClientRecord record : records) {
                packages.add(record.packageName);
                boolean previouslyAllowed = record.allowed;
                record.allowed = allowed;
                if (record.pid == requestPid) {
                    record.dispatchRequestPermissionResult(requestCode, allowed);
                } else if (!allowed && previouslyAllowed) {
                    // Only force-stop if access was revoked or denied, ensuring revoked processes
                    // cannot continue making calls with stale assumptions. When granted, record.allowed
                    // is already set to true above, avoiding abrupt package death mid-flow (#488).
                    ActivityManagerApis.forceStopPackageNoThrow(record.packageName, UserHandleCompat.getUserId(record.uid));
                }
            }
        }

        if (!onetime) {
            configManager.update(requestUid, packages, ConfigManager.MASK_PERMISSION, allowed ? ConfigManager.FLAG_ALLOWED : ConfigManager.FLAG_DENIED);
        }

        if (!onetime && allowed) {
            int userId = UserHandleCompat.getUserId(requestUid);

            for (String packageName : PackageManagerApis.getPackagesForUidNoThrow(requestUid)) {
                PackageInfo pi = Android17Compat.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId);
                if (pi == null || pi.requestedPermissions == null) {
                    continue;
                }

                String permToGrant = null;
                if (ArraysKt.contains(pi.requestedPermissions, PERMISSION)) {
                    permToGrant = PERMISSION;
                } else if (ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_ORIGINAL)) {
                    permToGrant = ServerConstants.PERMISSION_ORIGINAL;
                } else if (ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_LEGACY)) {
                    permToGrant = ServerConstants.PERMISSION_LEGACY;
                }

                if (permToGrant == null) {
                    continue;
                }

                int deviceId = 0;//Context.DEVICE_ID_DEFAULT
                if (allowed) {
                    try {
                        Android17Compat.grantRuntimePermission(packageName, permToGrant, userId);
                    } catch (Throwable e) {
                        LOGGER.w(e, "grantRuntimePermission failed for %s (%s)", permToGrant, packageName);
                    }
                } else {
                    try {
                        Android17Compat.revokeRuntimePermission(packageName, permToGrant, userId);
                    } catch (Throwable e) {
                        LOGGER.w(e, "revokeRuntimePermission failed for %s (%s)", permToGrant, packageName);
                    }
                }
            }
        }
        return outcome;
    }

    private int  getFlagsForUidInternal(int uid, int mask, boolean allowRuntimePermission) {
        return getFlagsForUidInternal(configManager.find(uid), uid, mask, allowRuntimePermission);
    }

    private int getFlagsForUidInternal(@Nullable ShizukuConfig.PackageEntry entry, int uid, int mask, boolean allowRuntimePermission) {
        if (entry != null) {
            return entry.flags & mask;
        }

        if (allowRuntimePermission && (mask & ConfigManager.MASK_PERMISSION) != 0) {
            int userId = UserHandleCompat.getUserId(uid);
            for (String packageName : PackageManagerApis.getPackagesForUidNoThrow(uid)) {
                try {
                    PackageInfo pi = Android17Compat.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId);
                    if (pi == null || pi.requestedPermissions == null) continue;
                    if ((Android17Compat.checkPermission(PERMISSION, uid) == PackageManager.PERMISSION_GRANTED
                            && PermissionDefiners.isTrusted(PERMISSION, this::isManagerAppId)) ||
                        (Android17Compat.checkPermission(ServerConstants.PERMISSION_LEGACY, uid) == PackageManager.PERMISSION_GRANTED
                            && PermissionDefiners.isTrusted(ServerConstants.PERMISSION_LEGACY, this::isManagerAppId)) ||
                        (Android17Compat.checkPermission(ServerConstants.PERMISSION_ORIGINAL, uid) == PackageManager.PERMISSION_GRANTED
                            && PermissionDefiners.isTrusted(ServerConstants.PERMISSION_ORIGINAL, this::isManagerAppId))) {
                        return ConfigManager.FLAG_ALLOWED;
                    }
                } catch (Throwable e) {
                    LOGGER.w("getFlagsForUid");
                }
            }
        }
        return 0;
    }

    @Override
    public int getFlagsForUid(int uid, int mask) {
        if (!isManagerAppId(UserHandleCompat.getAppId(Binder.getCallingUid()))) {
            LOGGER.w("updateFlagsForUid is allowed to be called only from the manager");
            return 0;
        }
        if (configManager.runtimeSignerAllows(uid, false)) {
            return getFlagsForUidInternal(configManager.find(uid, true), uid, mask, false)
                    | (mask & TrustedSigners.FLAG_ALWAYS_ALLOWED);
        }
        if ((mask & TrustedSigners.FLAG_ALWAYS_ALLOWED) == 0) {
            return getFlagsForUidInternal(configManager.find(uid, ShizukuConfigManager.TrustQuery.MANAGER), uid, mask, true);
        }
        // One lookup decides both the grant and the lock, so the manager never sees "locked"
        // next to a grant computed from a different answer.
        boolean trusted = configManager.isTrustedSignerUid(uid, ShizukuConfigManager.TrustQuery.MANAGER);
        int storedMask = mask & ~TrustedSigners.FLAG_ALWAYS_ALLOWED;
        int flags = storedMask != 0
                ? getFlagsForUidInternal(configManager.find(uid, trusted), uid, storedMask, true)
                : 0;
        if (trusted) {
            flags |= TrustedSigners.FLAG_ALWAYS_ALLOWED;
        }
        return flags;
    }

    @Override
    public void updateFlagsForUid(int uid, int mask, int value) throws RemoteException {
        if (!isManagerAppId(UserHandleCompat.getAppId(Binder.getCallingUid()))) {
            LOGGER.w("updateFlagsForUid is allowed to be called only from the manager");
            return;
        }

        if ((mask & ConfigManager.MASK_PERMISSION) != 0 && configManager.runtimeSignerAllows(uid, false)) {
            mask &= ~ConfigManager.MASK_PERMISSION;
            if (mask == 0) return;
        }

        // find() keeps a trusted signer allowed whatever is stored, so a revoke here would only
        // force-stop the app and tear down its user services for nothing.
        if (ShizukuConfigManager.clearsAllowed(mask, value)
                && configManager.isTrustedSignerUid(uid, ShizukuConfigManager.TrustQuery.MANAGER)) {
            LOGGER.i("updateFlagsForUid: uid %d is signed by a trusted key; ignoring revoke", uid);
            mask &= ~ConfigManager.MASK_PERMISSION;
            if (mask == 0) {
                return;
            }
        }

        int userId = UserHandleCompat.getUserId(uid);
        List<String> packagesForUid = PackageManagerApis.getPackagesForUidNoThrow(uid);

        if ((mask & ConfigManager.MASK_PERMISSION) != 0) {
            boolean allowed = (value & ConfigManager.FLAG_ALLOWED) != 0;
            boolean denied = (value & ConfigManager.FLAG_DENIED) != 0;

            List<ClientRecord> records = clientManager.findClients(uid);
            for (ClientRecord record : records) {
                if (allowed) {
                    // If this client already connected while denied (e.g. it auto-started before
                    // the user got to authorize it here), it cached that denial the moment it
                    // attached - Shizuku.checkSelfPermission()'s cached `permissionGranted` field is
                    // only ever set from attachApplication()'s reply, and there's no protocol-level
                    // way to push a correction to an already-connected client: dispatchRequestPermissionResult
                    // requires a caller-chosen requestCode tied to an active requestPermission() call
                    // we were never given, and re-sending the same server binder is a no-op client-
                    // side (onBinderReceived() short-circuits on `binder == newBinder`). Force-
                    // stopping mirrors the revoke branch below, which already relies on this being
                    // the only reliable way to make a live client observe a permission change - the
                    // app's next launch gets a fresh attachApplication() handshake reflecting the new
                    // grant instead of silently showing stale "not granted" state until manually
                    // killed (#371 - reported via LSPatch: granted in Shizuku+'s own UI, but the app
                    // itself kept showing "Shizuku is running but I don't have access").
                    if (!record.allowed) {
                        ActivityManagerApis.forceStopPackageNoThrow(record.packageName, UserHandleCompat.getUserId(record.uid));
                    }
                    record.allowed = true;
                } else {
                    record.allowed = false;
                    ActivityManagerApis.forceStopPackageNoThrow(record.packageName, UserHandleCompat.getUserId(record.uid));
                    getUserServiceManager().removeProfileServices(record.packageName, userId);
                }
            }

            for (String packageName : packagesForUid) {
                PackageInfo pi = Android17Compat.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId);
                if (pi == null || pi.requestedPermissions == null) {
                    continue;
                }

                String permToGrant = null;
                if (ArraysKt.contains(pi.requestedPermissions, PERMISSION)) {
                    permToGrant = PERMISSION;
                } else if (ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_ORIGINAL)) {
                    permToGrant = ServerConstants.PERMISSION_ORIGINAL;
                } else if (ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_LEGACY)) {
                    permToGrant = ServerConstants.PERMISSION_LEGACY;
                }

                if (permToGrant == null) {
                    continue;
                }

                int deviceId = 0;//Context.DEVICE_ID_DEFAULT
                if (allowed) {
                    try {
                        Android17Compat.grantRuntimePermission(packageName, permToGrant, userId);
                    } catch (Throwable e) {
                        LOGGER.w(e, "grantRuntimePermission failed for %s (%s)", permToGrant, packageName);
                    }
                } else {
                    try {
                        Android17Compat.revokeRuntimePermission(packageName, permToGrant, userId);
                    } catch (Throwable e) {
                        LOGGER.w(e, "revokeRuntimePermission failed for %s (%s)", permToGrant, packageName);
                    }
                    getUserServiceManager().removeProfileServices(packageName, userId);
                }
            }
        }

        // Recording the actual package names here (rather than null) matters: both
        // getApplications()'s per-package membership filter and ShizukuConfigManager's
        // startup reconciliation ("did this uid's package set change since we last saw it?")
        // treat an entry with an empty/unrecorded packages list as "doesn't cover any package
        // for this uid" - which made every toggle-authorized app either vanish from the
        // authorized-apps list on the very next refresh, or get pruned outright the next time
        // the server restarted, even though nothing about the app had actually changed.
        configManager.update(uid, packagesForUid, mask, value);
    }

    // Each flavor owns a different no-backup file. Only the manager whose APK started this
    // server may reconcile policy; a second installed flavor must not replay its own snapshot.
    private int signerPolicyProfile() {
        int uid = Binder.getCallingUid();
        long token = Binder.clearCallingIdentity();
        try {
            ApplicationInfo primary = getManagerApplicationInfo();
            if (primary == null || UserHandleCompat.getAppId(primary.uid) != UserHandleCompat.getAppId(uid)) {
                throw new SecurityException("Signer policy belongs to the serving manager flavor");
            }
            return UserHandleCompat.getUserId(uid);
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private final Object runtimeSignerEditLock = new Object();

    private void revokeRuntimeClients(int userId) {
        IllegalStateException failure = null;
        for (java.util.Map.Entry<Integer, java.util.Set<String>> recipient : configManager.recipientsInProfile(userId).entrySet()) {
            int uid = recipient.getKey();
            try {
                if (configManager.runtimeSignerAllows(uid, false)) continue;
                boolean independent = (getFlagsForUidInternal(uid, ConfigManager.MASK_PERMISSION, true)
                        & ConfigManager.FLAG_ALLOWED) != 0;
                if (!independent && clientManager.findClients(uid).stream().noneMatch(record -> record.allowed)) {
                    for (String name : recipient.getValue()) {
                        getUserServiceManager().removeProfileServices(name, userId);
                        ApplicationInfo current = Android17Compat.getApplicationInfo(name, 0, userId);
                        if (current == null || current.uid == uid) ActivityManagerApis.forceStopPackage(name, userId);
                    }
                }
                configManager.finishRecipientTeardown(userId, uid, recipient.getValue());
            } catch (Exception e) {
                LOGGER.w(e, "cannot finish signer-policy teardown for uid %d", uid);
                failure = new IllegalStateException("Policy applied; retry synchronization to finish stopping affected clients", e);
            }
        }
        if (failure != null) throw failure;
    }

    private ParcelableListSlice<PackageInfo> getApplications(int userId, ShizukuConfigManager.TrustQuery trustQuery) {
        List<PackageInfo> list = new ArrayList<>();
        List<Integer> users = new ArrayList<>();
        if (userId == -1) {
            users.addAll(UserListCompat.getUserIdsNoThrow());
        } else {
            users.add(userId);
        }

        for (int user : users) {
            for (PackageInfo pi : InstalledPackagesCompat.getInstalledPackagesNoThrow(PackageManager.GET_META_DATA | PackageManager.GET_PERMISSIONS, user)) {
                if (Objects.equals(MANAGER_APPLICATION_ID, pi.packageName)) continue;
                if (pi.applicationInfo == null) continue;

                int uid = pi.applicationInfo.uid;
                try {
                    if (isHidden(uid)) continue;
                } catch (RemoteException e) {
                    continue;
                }
                
                int flags = 0;
                ShizukuConfig.PackageEntry entry = configManager.find(uid, trustQuery);
                if (entry != null) {
                    // An empty packages list means no package name was ever recorded for this
                    // uid (e.g. an entry written before updateFlagsForUid started recording
                    // them) - treat that as unrestricted rather than as "matches nothing", or
                    // this package silently vanishes from the authorized-apps list entirely.
                    if (entry.packages != null && !entry.packages.isEmpty() && !entry.packages.contains(pi.packageName))
                        continue;
                    flags = entry.flags & ConfigManager.MASK_PERMISSION;
                }

                if (flags != 0 || (trustQuery == ShizukuConfigManager.TrustQuery.MANAGER
                        && configManager.runtimeSignerAllows(uid, false))) {
                    list.add(pi);
                } else if (pi.requestedPermissions != null && (
                        ArraysKt.contains(pi.requestedPermissions, PERMISSION) ||
                        ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_LEGACY) ||
                        ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_ORIGINAL)
                )) {
                    list.add(pi);
                } else if (pi.applicationInfo.metaData != null
                        && (pi.applicationInfo.metaData.getBoolean("af.shizuku.client.V3_SUPPORT", false)
                        || pi.applicationInfo.metaData.getBoolean("moe.shizuku.client.V3_SUPPORT", false))) {
                    list.add(pi);
                }
            }

        }
        return new ParcelableListSlice<>(list);
    }

    /**
     * Whether a client's grantRuntimePermission / revokeRuntimePermission transaction (10005 / 10006)
     * may go ahead.
     *
     * <p>Neither the transaction nor the caller's own grant says anything about which permission is
     * meant, so the Shizuku API permission, in any of its three spellings, is refused here: handing
     * it to another app is a silent grant of Shizuku access with no consent dialog, and taking it
     * away signs that app out behind the user's back. The manager authorizes apps through its own
     * call, not through these transactions. The per-app "appops" scope applies too, as it already
     * does for the permission manager's binder (#645); these two transactions are answered here and
     * never reach isBinderCallBlocked().
     */
    boolean mayChangeRuntimePermission(int callingUid, String permission) {
        if (permission == null || permission.isEmpty()) {
            return false;
        }
        if (ServerConstants.isApiPermission(permission)) {
            LOGGER.w("Runtime permission change refused: %s is a Shizuku API permission (UID=%d)", permission, callingUid);
            return false;
        }
        if (isAppScopeDisabled(callingUid, null, "appops")) {
            LOGGER.w("Runtime permission change blocked by per-app scope 'appops': UID=%d, permission=%s", callingUid, permission);
            return false;
        }
        return true;
    }

    /**
     * RishService's createHost: Service's constructor starts the rish codes at 30000
     * ({@code RishConfig.init}), and createHost is the first.
     */
    static final int RISH_TRANSACTION_createHost = 30000;

    @Override
    public boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == af.shizuku.starter.ServiceStarter.CHECK_LAUNCH_TRANSACTION) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            if (Binder.getCallingUid() != android.os.Process.myUid()) {
                throw new SecurityException("Only the privileged starter can validate a launch");
            }
            String token = data.readString();
            synchronized (runtimeSignerEditLock) {
                int owner = getUserServiceManager().uidForLaunchToken(token);
                boolean active = owner >= 0 && (owner == android.os.Process.myUid()
                        || isManagerAppId(UserHandleCompat.getAppId(owner))
                        || configManager.runtimeSignerAllows(owner, true)
                        || (getFlagsForUidInternal(owner, ConfigManager.MASK_PERMISSION, true) & ConfigManager.FLAG_ALLOWED) != 0
                        || clientManager.findClients(owner).stream().anyMatch(record -> record.allowed));
                reply.writeNoException();
                reply.writeInt(active ? 1 : 0);
            }
            return true;
        }
        if (isFeatureEnabled("binder_logging")) {
            // Resolve the method name from the AIDL-generated TRANSACTION_* constant via reflection.
            rikka.shizuku.server.util.BinderCallLogger.log(
                true, moe.shizuku.server.IShizukuService.Stub.class, code, Binder.getCallingUid()
            );
        }
        // enforceInterface() only validates the AIDL descriptor token, not caller identity — every
        // branch here additionally needs enforceCallingPermission(), matching every other exposed
        // method in Service.java. Without it, any process with a live IShizukuService binder could
        // read the full installed-package list (getApplications) or, worst case, receive the raw
        // DevicePolicyManager system binder (getDhizukuBinder) with zero authorization.
        if (code == RISH_TRANSACTION_createHost) {
            // rish is an interactive shell for the caller, answered by RishService in
            // Service.onTransact; the per-app scopes apply to it as they do to newProcess.
            enforceCallingPermission("createHost");
            enforceShellAllowed(Binder.getCallingUid(), null, "rish");
        }
        if (code == ServerConstants.BINDER_TRANSACTION_getApplications) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            enforceCallingPermission("getApplications");
            int userId = data.readInt();
            // One find() per installed package: any granted client may ask, so only the manager's
            // list pays for signer lookups; others see trust only from a cached positive.
            ShizukuConfigManager.TrustQuery trustQuery = isManagerAppId(UserHandleCompat.getAppId(Binder.getCallingUid()))
                    ? ShizukuConfigManager.TrustQuery.MANAGER
                    : ShizukuConfigManager.TrustQuery.CACHED_ONLY;
            ParcelableListSlice<PackageInfo> result = getApplications(userId, trustQuery);
            reply.writeNoException();
            result.writeToParcel(reply, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
            return true;
        } else if (code == ServerConstants.BINDER_TRANSACTION_isCustomApiEnabled) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            enforceCallingPermission("isCustomApiEnabled");
            reply.writeNoException();
            reply.writeInt(1); // Shizuku+ server always has it enabled at server level if running
            return true;
        } else if (code == ServerConstants.BINDER_TRANSACTION_getDhizukuBinder) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            enforceCallingPermission("getDhizukuBinder");
            // In Shizuku+, we share the DevicePolicyManager binder if Dhizuku mode is "active"
            // (The manager app controls this via settings, but the server just provides the binder if asked)
            IBinder dpm = ServiceManager.getService(Context.DEVICE_POLICY_SERVICE);
            reply.writeNoException();
            reply.writeStrongBinder(dpm);
            return true;
        } else if (code == ServerConstants.BINDER_TRANSACTION_getServerPatchVersion) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            enforceCallingPermission("getServerPatchVersion");
            reply.writeNoException();
            reply.writeInt(ShizukuApiConstants.SERVER_PATCH_VERSION);
            return true;
        } else if (code == ServerConstants.BINDER_TRANSACTION_grantRuntimePermission) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            enforceCallingPermission("grantRuntimePermission");
            String packageName = data.readString();
            String permissionName = data.readString();
            int userId = data.readInt();
            reply.writeNoException();
            if (!mayChangeRuntimePermission(Binder.getCallingUid(), permissionName)) {
                reply.writeInt(0);
                return true;
            }
            try {
                Android17Compat.grantRuntimePermission(packageName, permissionName, userId);
                reply.writeInt(1);
            } catch (Throwable e) {
                LOGGER.w(e, "grantRuntimePermission %s %s (user %d) failed", packageName, permissionName, userId);
                reply.writeInt(0);
            }
            return true;
        } else if (code == ServerConstants.BINDER_TRANSACTION_revokeRuntimePermission) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            enforceCallingPermission("revokeRuntimePermission");
            String packageName = data.readString();
            String permissionName = data.readString();
            int userId = data.readInt();
            reply.writeNoException();
            if (!mayChangeRuntimePermission(Binder.getCallingUid(), permissionName)) {
                reply.writeInt(0);
                return true;
            }
            try {
                Android17Compat.revokeRuntimePermission(packageName, permissionName, userId);
                reply.writeInt(1);
            } catch (Throwable e) {
                LOGGER.w(e, "revokeRuntimePermission %s %s (user %d) failed", packageName, permissionName, userId);
                reply.writeInt(0);
            }
            return true;
        }
        // An AIDL method declared "= N" is transaction FIRST_CALL_TRANSACTION + N on the wire. The
        // hand-written switch in Service.onTransact() matches bare N for a few methods, so three
        // wire codes from standard clients would be answered as the wrong method. Take them here,
        // before that switch sees them.
        if (code == IBinder.FIRST_CALL_TRANSACTION + 2 /* getVersion; the switch answers getUid */) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            int version = getVersion();
            reply.writeNoException();
            reply.writeInt(version);
            return true;
        } else if (code == IBinder.FIRST_CALL_TRANSACTION + 16 /* 17: two different calls share this code */) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            // Told apart by the parcel, never by the caller. The generated
            // shouldShowRequestPermissionRationale() of every client library sends 17 with no
            // arguments. The ShizukuPlus client library's attachApplication sends a bare 17 with
            // (binder, int, Bundle) (api Shizuku.java attachApplicationV13): that one falls through
            // to Service.onTransact, which rewinds the parcel and attaches. Answering it as the
            // rationale left every ShizukuPlus-library client, this manager and its rish shell
            // included, unattached.
            if (data.dataAvail() == 0) {
                boolean rationale = shouldShowRequestPermissionRationale();
                reply.writeNoException();
                reply.writeInt(rationale ? 1 : 0);
                return true;
            }
        } else if (code == IBinder.FIRST_CALL_TRANSACTION + 13 /* attachApplication(IBinder, String) from API <= 12; the switch runs requestPermission */) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            IBinder application = data.readStrongBinder();
            Bundle args = new Bundle();
            args.putString(ShizukuApiConstants.ATTACH_APPLICATION_PACKAGE_NAME, data.readString());
            // No API version in args: the client is treated as pre-v13.
            attachApplication(IShizukuApplication.Stub.asInterface(application), args);
            reply.writeNoException();
            return true;
        }
        if (code == TrustedSigners.CONFIRMATION_TRANSACTION && (flags & IBinder.FLAG_ONEWAY) == 0) {
            // The manager sends Deny without FLAG_ONEWAY to learn what took effect; the AIDL
            // handler for this oneway method would run it but write no reply. Same parcel layout.
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            int requestUid = data.readInt();
            int requestPid = data.readInt();
            int requestCode = data.readInt();
            Bundle result = data.readInt() != 0 ? Bundle.CREATOR.createFromParcel(data) : null;
            int outcome = confirmPermission(requestUid, requestPid, requestCode, result);
            reply.writeNoException();
            reply.writeInt(outcome);
            return true;
        }
        // A signer decision stays derived: never set ClientRecord.allowed or write an ordinary
        // Android runtime permission in response to an enrollment.
        if ((code == IBinder.FIRST_CALL_TRANSACTION + 14 || code == IBinder.FIRST_CALL_TRANSACTION + 15)
                && configManager.runtimeSignerAllows(Binder.getCallingUid(), true)) {
            data.enforceInterface(ShizukuApiConstants.BINDER_DESCRIPTOR);
            if (code == IBinder.FIRST_CALL_TRANSACTION + 14) {
                ClientRecord record = clientManager.requireClient(Binder.getCallingUid(), Binder.getCallingPid());
                record.dispatchRequestPermissionResult(data.readInt(), true);
                reply.writeNoException();
            } else {
                reply.writeNoException();
                reply.writeInt(1);
            }
            return true;
        }
        if (code == IBinder.FIRST_CALL_TRANSACTION + 15 /* checkSelfPermission */) {
            reconcileTrustedClients(Binder.getCallingUid());
        }
        try {
            return super.onTransact(code, data, reply, flags);
        } catch (SecurityException e) {
            // Denials are already logged where they are thrown.
            throw e;
        } catch (RuntimeException e) {
            // Binder hands the exception back to the caller without logging it here, which
            // leaves a client-side "IllegalStateException" with no server-side trace.
            LOGGER.w(e, "onTransact code=%d from uid=%d pid=%d failed", code, Binder.getCallingUid(), Binder.getCallingPid());
            throw e;
        }
    }

    // Service.checkSelfPermission() is final and answers from the attached record's flag, which
    // attach set once. If the signer lookup failed then, a trusted client that only polls would
    // stay denied while the manager shows it locked on, so bring its records in line with find()
    // first. Only unallowed records cost a lookup, and TrustedSignerCache rate-limits negatives
    // and charges it to the global budget.
    private void reconcileTrustedClients(int callingUid) {
        if (callingUid == OsUtils.getUid()) {
            return;
        }
        List<ClientRecord> unallowed = new ArrayList<>();
        for (ClientRecord record : clientManager.findClients(callingUid)) {
            if (!record.allowed) {
                unallowed.add(record);
            }
        }
        if (unallowed.isEmpty() || !configManager.isTrustedSignerUid(callingUid)) {
            return;
        }
        LOGGER.i("checkSelfPermission: uid %d is signed by a trusted key; allowing its attached clients", callingUid);
        for (ClientRecord record : unallowed) {
            record.allowed = true;
        }
    }

    void sendBinderToClient() {
        for (int userId : UserListCompat.getUserIdsNoThrow()) {
            sendBinderToClient(this, userId);
        }
    }

    private static void sendBinderToClient(Binder binder, int userId) {
        try {
            java.util.Set<String> runningPackages = new java.util.HashSet<>();
            try {
                java.util.List<android.app.ActivityManager.RunningAppProcessInfo> processes = null;
                try {
                    java.lang.reflect.Method getService = android.app.ActivityManager.class.getMethod("getService");
                    Object am = getService.invoke(null);
                    processes = (java.util.List<android.app.ActivityManager.RunningAppProcessInfo>) am.getClass().getMethod("getRunningAppProcesses").invoke(am);
                } catch (Throwable t) {
                    try {
                        java.lang.reflect.Method getDefault = Class.forName("android.app.ActivityManagerNative").getMethod("getDefault");
                        Object am = getDefault.invoke(null);
                        processes = (java.util.List<android.app.ActivityManager.RunningAppProcessInfo>) am.getClass().getMethod("getRunningAppProcesses").invoke(am);
                    } catch (Throwable ignored) {
                    }
                }
                if (processes != null) {
                    for (android.app.ActivityManager.RunningAppProcessInfo process : processes) {
                        if (process.pkgList != null) {
                            for (String pkg : process.pkgList) {
                                runningPackages.add(pkg);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            // Only running apps get the binder now, so look up just those (tens of packages)
            // instead of every installed package with its full permission list (1000+ on a
            // typical phone) - this was most of the time between "starting server" and the
            // first binder delivery. The manager is skipped: sendBinderToManager() covers it,
            // with its own retry, and sending here too delivered it twice.
            Stream<PackageInfo> packages =
                runningPackages.stream()
                .filter(name -> !MANAGER_APPLICATION_ID.equals(name))
                .map(name -> Android17Compat.getPackageInfo(name, PackageManager.GET_PERMISSIONS, userId))
                .filter(pi -> pi != null && pi.requestedPermissions != null)
                .filter(pi -> ArraysKt.contains(pi.requestedPermissions, PERMISSION) ||
                              ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_LEGACY) ||
                              ArraysKt.contains(pi.requestedPermissions, ServerConstants.PERMISSION_ORIGINAL));

            // NOT sendBinderToUserAppWithRetry: the same force-stop hazard that caused the
            // PackageInstaller NPE on the live observer path (#386) applies here too — an app
            // could be mid-PackageInstaller session when the server restarts. The 2-second
            // delayed catchUpAlreadyRunningClients() pass in BinderSender is the appropriate
            // place for force-stop retries; by that point the server is stable and any
            // in-flight session from before the restart is already broken.
            LOGGER.i("sending binders");
            packages
                .parallel()
                .forEach(pi -> {
                    sendBinderToUserApp(binder, pi.packageName, userId);
                });
            LOGGER.i("sent binders");
        } catch (Throwable tr) {
            LOGGER.e("exception when call getInstalledPackages", tr);
        }
    }

    void sendBinderToManager() {
        sendBinderToManager(this);
    }

    private static String getSecondaryManagerPackage() {
        String other = ServerConstants.DROPIN_APPLICATION_ID.equals(MANAGER_APPLICATION_ID)
                ? ServerConstants.PLUS_APPLICATION_ID
                : ServerConstants.DROPIN_APPLICATION_ID;
        // Only while it counts as the manager (ManagerFlavours: signed like it).
        return ManagerFlavours.resolveSecondary().uid >= 0 ? other : null;
    }

    /** Set by [sendBinderToUserApp] on this thread when its last call failed because a binder died mid-call. */
    private static final ThreadLocal<Boolean> sLastSendBinderDied = new ThreadLocal<>();

    /**
     * Force-stopping the manager and retrying only helps a failure the server can fix. It does not
     * when system_server or the target died mid-call (the logs of the 2026-11-22 crash show the kill
     * firing 2 ms after system_server was already gone), or in a profile where the manager is not
     * installed (Secure Folder, work profile): that is not a failed delivery.
     */
    private static boolean worthForceStoppingManager(int userId) {
        if (Boolean.TRUE.equals(sLastSendBinderDied.get())) {
            LOGGER.w("not restarting %s in user %d: a binder died during the send", MANAGER_APPLICATION_ID, userId);
            return false;
        }
        if (Android17Compat.getApplicationInfo(MANAGER_APPLICATION_ID, 0, userId) == null) {
            LOGGER.d("%s is not installed in user %d, nothing to restart", MANAGER_APPLICATION_ID, userId);
            return false;
        }
        return true;
    }

    private static void sendBinderToManager(Binder binder) {
        String secondaryPkg = getSecondaryManagerPackage();
        java.util.List<Integer> failedUserIds = new java.util.ArrayList<>();
        for (int userId : UserListCompat.getUserIdsNoThrow()) {
            boolean success = sendBinderToUserApp(binder, MANAGER_APPLICATION_ID, userId);
            if (!success && worthForceStoppingManager(userId)) {
                failedUserIds.add(userId);
            }
            if (secondaryPkg != null) {
                sendBinderToUserApp(binder, secondaryPkg, userId);
            }
        }
        if (!failedUserIds.isEmpty()) {
            // For unknown reason, sometimes this could happen
            // Kill Shizuku app and try again could work
            for (int userId : failedUserIds) {
                try {
                    LOGGER.w("kill %s in user %d and try again", MANAGER_APPLICATION_ID, userId);
                    ActivityManagerApis.forceStopPackageNoThrow(MANAGER_APPLICATION_ID, userId);
                } catch (Throwable tr) {
                    LOGGER.e(tr, "failed to kill package");
                }
            }
            // On the main looper (the boot path) a blocking sleep would hold up everything queued
            // behind it, including the third-party pass; post the retry instead.
            Runnable retryAll = () -> {
                for (int userId : failedUserIds) {
                    try {
                        boolean success = sendBinderToUserApp(binder, MANAGER_APPLICATION_ID, userId);
                        if (success) {
                            LOGGER.i("retry succeeded for user %d", userId);
                        } else {
                            LOGGER.w("retry failed for user %d", userId);
                        }
                    } catch (Throwable tr) {
                        LOGGER.w(tr, "retry failed");
                    }
                }
            };
            if (Looper.myLooper() == Looper.getMainLooper()) {
                HandlerUtil.getMainHandler().postDelayed(retryAll, 1000);
            } else {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    LOGGER.w(e, "Interrupted while sleeping before retry");
                    Thread.currentThread().interrupt();
                }
                retryAll.run();
            }
        }
    }

    static void sendBinderToManager(Binder binder, int userId) {
        String secondaryPkg = getSecondaryManagerPackage();
        if (secondaryPkg != null) {
            sendBinderToUserApp(binder, secondaryPkg, userId);
        }
        boolean success = sendBinderToUserApp(binder, MANAGER_APPLICATION_ID, userId);
        if (!success && worthForceStoppingManager(userId)) {
            // For unknown reason, sometimes this could happens
            // Kill Shizuku app and try again could work
            try {
                LOGGER.w("kill %s in user %d and try again", MANAGER_APPLICATION_ID, userId);
                ActivityManagerApis.forceStopPackageNoThrow(MANAGER_APPLICATION_ID, userId);

                Runnable retryAction = () -> {
                    try {
                        boolean retrySuccess = sendBinderToUserApp(binder, MANAGER_APPLICATION_ID, userId);
                        if (retrySuccess) {
                            LOGGER.i("retry succeeded");
                        } else {
                            LOGGER.w("retry failed");
                        }
                    } catch (Throwable tr) {
                        LOGGER.w(tr, "retry failed");
                    }
                };

                if (Looper.myLooper() == Looper.getMainLooper()) {
                    HandlerUtil.getMainHandler().postDelayed(retryAction, 1000);
                } else {
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        LOGGER.w(e, "Interrupted while sleeping before retry");
                        Thread.currentThread().interrupt();
                    }
                    retryAction.run();
                }
            } catch (Throwable tr) {
                LOGGER.e(tr, "kill failed");
            }
        }
    }

    static boolean sendBinderToUserApp(Binder binder, String packageName, int userId) {
        sLastSendBinderDied.set(Boolean.FALSE);
        try {
            DeviceIdleControllerApis.addPowerSaveTempWhitelistApp(packageName, 30 * 1000, userId,
                    316/* PowerExemptionManager#REASON_SHELL */, "shell");
        } catch (Throwable tr) {
            LOGGER.w(tr, "Failed to add %d:%s to power save temp whitelist", userId, packageName);
        }

        String name = packageName + ".shizuku";
        IContentProvider provider = null;

        /*
         When we pass IBinder through binder (and really crossed process), the receive side (here is system_server process)
         will always get a new instance of android.os.BinderProxy.

         In the implementation of getContentProviderExternal and removeContentProviderExternal, received
         IBinder is used as the key of a HashMap. But hashCode() is not implemented by BinderProxy, so
         removeContentProviderExternal will never work.

         Luckily, we can pass null. When token is token, count will be used.
         */
        IBinder token = null;

        try {
            provider = ActivityManagerApis.getContentProviderExternal(name, userId, token, "com.android.shell");
            if (provider == null) {
                // The client app has no exported ShizukuProvider for this user: its setup, not a
                // server fault. WARN stays out of crash reports (SHIZUKUPLUS-8R/8P/9P).
                LOGGER.w("provider is null %s %d", name, userId);
                return false;
            }
            if (!provider.asBinder().pingBinder()) {
                LOGGER.w("provider is dead %s %d", name, userId);
                return false;
            }

            Bundle extra = new Bundle();
            boolean isManager = ServerConstants.MANAGER_APPLICATION_ID.equals(packageName)
                    || ServerConstants.DROPIN_APPLICATION_ID.equals(packageName)
                    || ServerConstants.PLUS_APPLICATION_ID.equals(packageName)
                    || "af.shizuku.manager".equals(packageName);

            if (isManager) {
                extra.putParcelable("af.shizuku.plus.api.intent.extra.BINDER", new af.shizuku.api.BinderContainer(binder));
                extra.putParcelable("rikka.shizuku.intent.extra.BINDER", new rikka.shizuku.BinderContainer(binder));
            }
            // rikka key omitted for non-managers: standard third-party apps compiled against
            // dev.rikka.shizuku:provider (Maven) have rikka.shizuku.BinderContainer ProGuard-stripped
            // (moe.shizuku.api.BinderContainer is the only kept class). Including the rikka key
            // triggers ClassNotFoundException / BadParcelableException inside Bundle.unparcel(), which
            // invalidates the entire bundle — including the moe key — on Android 11 (#446, #389).
            //
            // Apps built against the original Shizuku API get the service binder as it is: they
            // send the same wire codes as everyone else (see onTransact), so nothing is renumbered.
            extra.putParcelable("moe.shizuku.privileged.api.intent.extra.BINDER", new moe.shizuku.api.BinderContainer(binder));
            extra.putBinder("binder", binder);

            Bundle reply = IContentProviderUtils.callCompat(provider, null, name, "sendBinder", null, extra);
            if (reply != null) {
                LOGGER.i("send binder to user app %s in user %d", packageName, userId);
                return true;
            } else {
                LOGGER.w("failed to send binder to user app %s in user %d", packageName, userId);
                return false;
            }
        } catch (Throwable tr) {
            if (tr instanceof android.os.DeadObjectException) {
                sLastSendBinderDied.set(Boolean.TRUE);
            }
            LOGGER.w(tr, "failed to send binder to user app %s in user %d", packageName, userId);
            return false;
        } finally {
            if (provider != null) {
                try {
                    ActivityManagerApis.removeContentProviderExternal(name, token);
                } catch (Throwable tr) {
                    LOGGER.w(tr, "removeContentProviderExternal");
                }
            }
        }
    }

    // sendBinderToManager() (above) has always force-stopped + retried once on failure - "for
    // unknown reason, sometimes this could happen" per its own long-standing comment. Every
    // ordinary client (Hail, App Ops, WifiList, Tasker, ...) is delivered through the exact same
    // sendBinderToUserApp() via BinderSender.sendBinder()/ShizukuService.sendBinderToClient(),
    // and used to get this same treatment - upstream RikkaApps/Shizuku still has it - until
    // 827e1d27 ("improve startup speed") relocated the kill-and-retry exclusively into the
    // manager-only overloads and left this call site with no recovery at all (#371). A
    // provider.asBinder().pingBinder() failure ("provider is dead") is exactly what a frozen
    // target's ContentProvider binder looks like from the caller's side (a synchronous ping to a
    // Cached-Apps-Frozen process gets BR_FROZEN_REPLY, not a normal reply) - force-stopping lets
    // AMS restart the app fully unfrozen instead of racing the freezer a second time in place.
    // Each step that has a retry after it logs a warning; only the final failed retry is an error
    // (errors reach crash reports, and the steps alone fired hundreds of times a day).
    static boolean sendBinderToUserAppWithRetry(Binder binder, String packageName, int userId) {
        boolean success = sendBinderToUserApp(binder, packageName, userId);
        if (!success) {
            boolean killed = false;
            try {
                LOGGER.w("kill %s in user %d and try again", packageName, userId);
                ActivityManagerApis.forceStopPackageNoThrow(packageName, userId);
                killed = true;
            } catch (Throwable tr) {
                // forceStopPackageNoThrow is a NoThrow wrapper but can still throw RuntimeException
                // (SecurityException, DeadObjectException) if AMS is in a bad state. If it does,
                // postDelayed must not be silently swallowed by the same catch — the retry would
                // never fire and the app would be left permanently without a binder.
                LOGGER.e(tr, "kill failed for %s in user %d", packageName, userId);
            }
            if (killed) {
                // Two retries: 1s after force-stop (app may not have fully restarted yet on slow
                // devices), then 4s more (5s total) as a final attempt. A single 1s retry was
                // enough for most AOSP devices but missed the tail of slow-restart OEM builds
                // where the process hasn't finished cold-starting in 1s.
                HandlerUtil.getMainHandler().postDelayed(() -> {
                    try {
                        boolean retrySuccess = sendBinderToUserApp(binder, packageName, userId);
                        if (retrySuccess) {
                            LOGGER.i("retry #1 succeeded for %s in user %d", packageName, userId);
                        } else {
                            LOGGER.w("retry #1 failed for %s in user %d, scheduling retry #2", packageName, userId);
                            HandlerUtil.getMainHandler().postDelayed(() -> {
                                try {
                                    boolean retry2Success = sendBinderToUserApp(binder, packageName, userId);
                                    if (retry2Success) {
                                        LOGGER.i("retry #2 succeeded for %s in user %d", packageName, userId);
                                    } else {
                                        LOGGER.e("retry #2 failed for %s in user %d", packageName, userId);
                                    }
                                } catch (Throwable tr2) {
                                    LOGGER.e(tr2, "retry #2 failed for %s in user %d", packageName, userId);
                                }
                            }, 4000);
                        }
                    } catch (Throwable tr) {
                        LOGGER.w(tr, "retry #1 failed for %s in user %d", packageName, userId);
                    }
                }, 1000);
            }
        }
        return success;
    }

    // ------ Sui only ------

    @Override
    public IVirtualMachineManager getVirtualMachineManager() {
        enforceCallingPermission("getVirtualMachineManager");
        if (!isSubBinderAllowed(RULE_VIRTUAL_MACHINE_MANAGER)) return null;
        return virtualMachineManager.get();
    }

    @Override
    public IStorageProxy getStorageProxy() {
        enforceCallingPermission("getStorageProxy");
        if (!isSubBinderAllowed(RULE_STORAGE_PROXY)) return null;
        return storageProxy.get();
    }

    @Override
    public IAICorePlus getAICorePlus() {
        enforceCallingPermission("getAICorePlus");
        if (!isSubBinderAllowed(RULE_AI_CORE)) return null;
        return aiCorePlus;
    }

    @Override
    public IWindowManagerPlus getWindowManagerPlus() {
        enforceCallingPermission("getWindowManagerPlus");
        if (!isSubBinderAllowed(RULE_WINDOW_MANAGER)) return null;
        return windowManagerPlus.get();
    }

    @Override
    public IContinuityBridge getContinuityBridge() {
        enforceCallingPermission("getContinuityBridge");
        if (!isSubBinderAllowed(RULE_CONTINUITY_BRIDGE)) return null;
        return continuityBridge.get();
    }

    @Override
    public IOverlayManagerPlus getOverlayManagerPlus() {
        enforceCallingPermission("getOverlayManagerPlus");
        if (!isSubBinderAllowed(RULE_OVERLAY_MANAGER)) return null;
        return overlayManagerPlus.get();
    }

    @Override
    public INetworkGovernorPlus getNetworkGovernorPlus() {
        enforceCallingPermission("getNetworkGovernorPlus");
        if (!isSubBinderAllowed(RULE_NETWORK_GOVERNOR)) return null;
        return networkGovernorPlus.get();
    }

    @Override
    public IActivityManagerPlus getActivityManagerPlus() {
        enforceCallingPermission("getActivityManagerPlus");
        if (!isSubBinderAllowed(RULE_ACTIVITY_MANAGER)) return null;
        return activityManagerPlus.get();
    }

    @Override
    public ITaskManagerPlus getTaskManagerPlus() {
        enforceCallingPermission("getTaskManagerPlus");
        if (!isSubBinderAllowed(RULE_TASK_MANAGER)) return null;
        return taskManagerPlus.get();
    }

    @Override
    public IStatusBarGovernorPlus getStatusBarGovernorPlus() {
        enforceCallingPermission("getStatusBarGovernorPlus");
        if (!isSubBinderAllowed(RULE_STATUS_BAR_GOVERNOR)) return null;
        return statusBarGovernorPlus.get();
    }

    @Override
    public IPackageGovernorPlus getPackageGovernorPlus() {
        enforceCallingPermission("getPackageGovernorPlus");
        if (!isSubBinderAllowed(RULE_PACKAGE_GOVERNOR)) return null;
        return packageGovernorPlus.get();
    }

    @Override
    public IDisplayTunerPlus getDisplayTunerPlus() {
        enforceCallingPermission("getDisplayTunerPlus");
        if (!isSubBinderAllowed(RULE_DISPLAY_TUNER)) return null;
        return displayTunerPlus.get();
    }

    @Override
    public IAppInspector getAppInspector() {
        enforceCallingPermission("getAppInspector");
        if (!isSubBinderAllowed(RULE_APP_INSPECTOR)) return null;
        return appInspector.get();
    }

    @Override
    public IPrivilegedDataSource getPrivilegedDataSource() {
        enforceCallingPermission("getPrivilegedDataSource");
        if (!isSubBinderAllowed(RULE_PRIVILEGED_DATA_SOURCE)) return null;
        return privilegedDataSource.get();
    }

    @Override
    public IBackupRestorePlus getBackupRestorePlus() {
        enforceCallingPermission("getBackupRestorePlus");
        if (!isSubBinderAllowed(RULE_BACKUP_RESTORE)) return null;
        return backupRestorePlus.get();
    }

    /**
     * Whether {@code callingUid} may be handed, or may call into, the sub-binder {@code rule}
     * describes. The scope check exempts the manager by itself (isAppScopeDisabled).
     */
    boolean isSubBinderAllowed(SubBinderRule rule, int callingUid, int callingPid) {
        for (String scope : rule.scopes) {
            if (isAppScopeDisabled(callingUid, null, scope)) return false;
        }
        boolean featureOn = rule.feature == null || isFeatureEnabled(rule.feature);
        boolean consentOn = rule.consent == null || isFeatureEnabled(rule.consent);
        if (featureOn && consentOn) return true;
        // The manager is exempt only where the rule says so, and only from the consent option
        // otherwise: an ordinary feature that is off stays off for it too.
        if (!featureOn && !rule.managerAlways) return false;
        return checkCallerManagerPermission(rule.name, callingUid, callingPid);
    }

    /** For the binder caller: the getter's caller, or inside a sub-binder's onTransact its client. */
    private boolean isSubBinderAllowed(SubBinderRule rule) {
        return isSubBinderAllowed(rule, Binder.getCallingUid(), Binder.getCallingPid());
    }

    /** The developer option is on, or the caller is the manager. */
    private boolean isRiskyBinderAllowed(String func, String featureKey) {
        if (isFeatureEnabled(featureKey)) return true;
        return checkCallerManagerPermission(func, Binder.getCallingUid(), Binder.getCallingPid());
    }

    @Override
    public IApkPatcher getApkPatcher() {
        enforceCallingPermission("getApkPatcher");
        if (!isSubBinderAllowed(RULE_APK_PATCHER)) return null;
        return apkPatcher.get();
    }

    @Override
    public IDeviceControlPlus getDeviceControlPlus() {
        enforceCallingPermission("getDeviceControlPlus");
        if (!isSubBinderAllowed(RULE_DEVICE_CONTROL)) return null;
        return deviceControlPlus.get();
    }

    @Override
    public void elevateApp(String packageName) {
        enforceCallingPermission("elevateApp");
        if (packageName == null || packageName.isEmpty()) return;

        int callingUid = Binder.getCallingUid();
        boolean isManager = (callingUid == managerAppId || callingUid == secondaryManagerAppId)
                && isManagerAppId(callingUid);
        ClientRecord caller = clientManager.findClient(callingUid, Binder.getCallingPid());
        if (!isManager && (caller == null || !packageName.equals(caller.packageName))) {
            LOGGER.e("elevateApp: caller may only elevate its own package, requested: " + packageName);
            return;
        }

        ApplicationInfo ai = Android17Compat.getApplicationInfo(packageName, 0, 0);
        if (ai == null) {
            LOGGER.e("elevateApp: Package not found: " + packageName);
            return;
        }

        // The caller's scopes, not the target's: an app may only name itself, and the manager
        // (the user acting) is never limited.
        elevateWithinScopes(packageName, ai.uid, callingUid, caller != null ? caller.packageName : null);
    }

    /** AppOps the manager itself needs; see grantManagerEssentialPermissions(). */
    private static final String[] MANAGER_APP_OPS = {
        "android:get_usage_stats",
        "android:schedule_exact_alarm",
    };

    /** Resolves an AppOps name ("android:...") to this Android version's op code, or -1. */
    private static int appOpFromName(String name) {
        try {
            Object op = android.app.AppOpsManager.class.getMethod("strOpToOp", String.class).invoke(null, name);
            return op instanceof Integer ? (Integer) op : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Sets each named op to MODE_ALLOWED for [uid]. Names, never numbers: op codes move between
     * Android versions, so a hard-coded number can grant something else entirely.
     */
    private void setAppOpsAllowedByName(String packageName, int uid, String[] opNames) {
        try {
            IBinder binder = ServiceManager.getService("appops");
            if (binder == null) return;
            Object service = Class.forName("com.android.internal.app.IAppOpsService$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, binder);
            java.lang.reflect.Method setMode = service.getClass().getMethod("setMode", int.class, int.class, String.class, int.class);
            for (String name : opNames) {
                int op = appOpFromName(name);
                if (op < 0) {
                    LOGGER.w("Plus: AppOps %s doesn't exist on this Android version, skipped", name);
                    continue;
                }
                try {
                    setMode.invoke(service, op, uid, packageName, 0); // 0 = MODE_ALLOWED
                } catch (Exception e) {
                    LOGGER.e(e, "Plus: Failed to allow %s for uid %d", name, uid);
                }
            }
        } catch (Exception e) {
            LOGGER.e(e, "Plus: AppOps update failed for " + packageName);
        }
    }

    /**
     * What elevateApp() (an authorized client elevating its own package) and the SU Bridge's
     * SELinux mapping grant - the ops the old numeric list documented, by name. 107, 111 and 119
     * had no documented meaning and are gone.
     */
    private static final String[] CLIENT_ELEVATION_APP_OPS = {
        "android:system_alert_window",
        "android:get_usage_stats",
        "android:write_settings",
        "android:request_install_packages",
        "android:manage_external_storage",
        "android:access_restricted_settings",
        "android:schedule_exact_alarm",
    };

    private static final String[] CLIENT_ELEVATION_PERMISSIONS = {
        "android.permission.WRITE_SECURE_SETTINGS",
        "android.permission.DUMP",
    };

    /** What one elevation hands out. */
    static final class Elevation {
        final String[] appOps;
        final String[] permissions;

        Elevation(String[] appOps, String[] permissions) {
            this.appOps = appOps;
            this.permissions = permissions;
        }
    }

    /**
     * What an elevation asked for by {@code callingUid} may include under its per-app API scopes
     * (#645), or null when it may include nothing. Elevation is AppOps and permission grants, so
     * the "appops" scope decides whether it happens at all, as it does for the permission
     * manager's binder and for transactions 10005/10006. The other scopes take out the parts that
     * would give back what they removed: "package_manager" the right to install packages,
     * "system_settings" the settings ops and WRITE_SECURE_SETTINGS. The manager is never limited
     * (isAppScopeDisabled).
     */
    Elevation elevationFor(int callingUid, String callingPkg) {
        if (isAppScopeDisabled(callingUid, callingPkg, "appops")) return null;
        boolean mayInstall = !isAppScopeDisabled(callingUid, callingPkg, "package_manager");
        boolean maySettings = !isAppScopeDisabled(callingUid, callingPkg, "system_settings");
        List<String> ops = new ArrayList<>();
        for (String op : CLIENT_ELEVATION_APP_OPS) {
            if (!mayInstall && op.equals("android:request_install_packages")) continue;
            if (!maySettings && (op.equals("android:write_settings") || op.equals("android:access_restricted_settings"))) continue;
            ops.add(op);
        }
        List<String> permissions = new ArrayList<>();
        for (String permission : CLIENT_ELEVATION_PERMISSIONS) {
            if (!maySettings && permission.equals("android.permission.WRITE_SECURE_SETTINGS")) continue;
            permissions.add(permission);
        }
        return new Elevation(ops.toArray(new String[0]), permissions.toArray(new String[0]));
    }

    /**
     * Elevates {@code packageName} as far as the caller's API scopes allow. Both ways in go
     * through here: elevateApp() and the SU Bridge's SELinux mapping.
     *
     * @return false when the caller's "appops" scope is off and nothing was done.
     */
    boolean elevateWithinScopes(String packageName, int uid, int callingUid, String callingPkg) {
        Elevation elevation = elevationFor(callingUid, callingPkg);
        if (elevation == null) {
            LOGGER.w("Elevation of %s blocked by per-app scope 'appops' (UID=%d)", packageName, callingUid);
            return false;
        }
        performAppOpsElevation(packageName, uid, elevation);
        return true;
    }

    private void performAppOpsElevation(String packageName, int uid, Elevation elevation) {
        LOGGER.i("Plus: elevating AppOps and permissions for " + packageName + " (UID " + uid + ")");
        try {
            setAppOpsAllowedByName(packageName, uid, elevation.appOps);
            // Also grant WRITE_SECURE_SETTINGS and DUMP via Binder IPC — no exec/fork required.
            for (String perm : elevation.permissions) {
                try {
                    Android17Compat.grantRuntimePermission(packageName, perm, UserHandleCompat.getUserId(uid));
                } catch (Exception e) {
                    // Fallback: pm grant exec (blocked on Samsung OneUI 8 SELinux)
                    try { Runtime.getRuntime().exec(new String[]{"pm", "grant", packageName, perm}).waitFor(); } catch (Exception ignored) {}
                }
            }
        } catch (Exception e) {
            LOGGER.e(e, "Plus: AppOps elevation failed for " + packageName);
        }
    }

    @Override
    public List<String> getRecentLogs() {
        enforceCallingPermission("getRecentLogs");
        List<String> all;
        synchronized (serverLogs) {
            all = new ArrayList<>(serverLogs);
        }
        int uid = Binder.getCallingUid();
        if (checkCallerManagerPermission("getRecentLogs", uid, Binder.getCallingPid())) return all;
        // Everyone else (the `plus log` command runs as the terminal app) gets what the user chose in
        // Developer options: nothing, its own entries (default), or every app's; commands hidden
        // unless the user turned them on.
        String mode = plusSettingsMap.get("plus_log_access");
        if ("off".equals(mode)) return new ArrayList<>();
        List<String> own = "all".equals(mode) ? null : PackageManagerApis.getPackagesForUidNoThrow(uid);
        boolean showCommands = "true".equals(plusSettingsMap.get("plus_log_show_commands"));
        List<String> out = new ArrayList<>();
        for (String entry : all) {
            // dispatchLog's format: "[HH:mm:ss] package: action"
            int start = entry.indexOf("] ");
            int end = start < 0 ? -1 : entry.indexOf(": ", start + 2);
            if (end < 0) continue;
            if (own != null && !own.contains(entry.substring(start + 2, end))) continue;
            out.add(showCommands || !entry.startsWith("su ", end + 2) ? entry : entry.substring(0, end + 2) + "su (command hidden)");
        }
        return out;
    }

    @Override
    public String getPlusSetting(String key) {
        if (TrustedSigners.POLICY_LIST.equals(key)) {
            enforceManagerPermission("getPlusSetting");
            int userId = signerPolicyProfile();
            long token = Binder.clearCallingIdentity();
            try {
                return configManager.listRuntimeSigners(userId);
            } finally {
                Binder.restoreCallingIdentity(token);
            }
        }
        enforceCallingPermission("getPlusSetting");
        // The user's private choices about other apps stay with the manager.
        if (key != null && MANAGER_ONLY_PLUS_SETTINGS.contains(key)
                && !checkCallerManagerPermission("getPlusSetting", Binder.getCallingUid(), Binder.getCallingPid())) {
            return null;
        }
        return plusSettingsMap.get(key);
    }

    private static final java.util.Set<String> MANAGER_ONLY_PLUS_SETTINGS = new java.util.HashSet<>(java.util.Arrays.asList(
            "shadow_hidden_packages", "per_app_disabled_scopes", "custom_su_path", SETTING_SHELL_ALLOWED_PACKAGES));

    @Override
    public boolean isPlusFeatureEnabled(String key) {
        enforceCallingPermission("isPlusFeatureEnabled");
        // The real flag, not the transact gate: per-app scopes must not make clients see the
        // firewall as switched on.
        return isFeatureEnabled(key);
    }

    private af.shizuku.server.IAIAutomationBridge aiAutomationBridge;

    @Override
    public void registerAIAutomationBridge(af.shizuku.server.IAIAutomationBridge bridge) {
        // Manager only: the bridge answers other clients' UI-hierarchy, touch and text requests,
        // so any granted app registering its own would intercept them.
        enforceManagerPermission("registerAIAutomationBridge");
        this.aiAutomationBridge = bridge;
        if (aiCorePlus != null) {
            aiCorePlus.setAutomationBridge(bridge);
        }
    }

    @Override
    public void dispatchPackageChanged(Intent intent) throws RemoteException {
        enforceManagerPermission("dispatchPackageChanged");
        String action = intent.getAction();
        if (Intent.ACTION_PACKAGE_REMOVED.equals(action) || Intent.ACTION_PACKAGE_REPLACED.equals(action)) {
            android.net.Uri data = intent.getData();
            if (data != null) {
                String packageName = data.getSchemeSpecificPart();
                if (packageName != null) {
                    clientManager.remove(packageName);
                }
            }
        }
    }

    @Override
    public boolean isHidden(int uid) throws RemoteException {
        // Nothing is hidden server-side yet: the manager keeps its 'hidden' state in its own
        // shared prefs. Any binder holder may call this for any uid, so if hidden state is ever
        // synced here, read the stored entry, not find(), which can start a signer lookup.
        return false;
    }

    /** Minimal thread-safe lazy holder (binder threads may race on first access). */
    private static final class Lazy<T> {
        private final java.util.function.Supplier<T> factory;
        private volatile T value;

        Lazy(java.util.function.Supplier<T> factory) {
            this.factory = factory;
        }

        T get() {
            T v = value;
            if (v == null) {
                synchronized (this) {
                    v = value;
                    if (v == null) {
                        v = factory.get();
                        value = v;
                    }
                }
            }
            return v;
        }
    }
}
