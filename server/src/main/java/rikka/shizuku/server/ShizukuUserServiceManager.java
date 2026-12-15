package rikka.shizuku.server;

import android.content.ComponentName;
import android.content.pm.PackageInfo;
import android.os.Binder;
import android.os.Bundle;


import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import af.shizuku.starter.ServiceStarter;
import af.shizuku.common.compat.Android17Compat;
import rikka.shizuku.ShizukuApiConstants;
import af.shizuku.common.util.UserHandleCompat;

public class ShizukuUserServiceManager extends UserServiceManager {

    private final Map<UserServiceRecord, ApkChangedListener> apkChangedListeners = new HashMap<>();
    private final Map<UserServiceRecord, LaunchOwner> owners = new HashMap<>();

    private static final class LaunchOwner {
        final String profile;
        final int uid;

        LaunchOwner(String profile, int uid) {
            this.profile = profile;
            this.uid = uid;
        }
    }

    private final java.util.function.IntPredicate shellScopeDisabled;
    private final Object scopeLock;

    /** @param shellScopeDisabled whether the calling uid has "shell" or any tool scope turned off. */
    public ShizukuUserServiceManager(java.util.function.IntPredicate shellScopeDisabled) {
        this(shellScopeDisabled, new Object());
    }

    /**
     * @param shellScopeDisabled whether the calling uid has "shell" or any tool scope turned off.
     * @param scopeLock lock shared with {@link ShizukuService#setPlusSetting} so a scope disable
     *     and {@link #addUserService} cannot race.
     */
    public ShizukuUserServiceManager(java.util.function.IntPredicate shellScopeDisabled, Object scopeLock) {
        super();
        this.shellScopeDisabled = shellScopeDisabled;
        this.scopeLock = scopeLock != null ? scopeLock : new Object();
    }

    @Override
    public int addUserService(moe.shizuku.server.IShizukuServiceConnection conn, android.os.Bundle options, int callingApiVersion) {
        int callingUid = android.os.Binder.getCallingUid();
        synchronized (scopeLock) {
            if (shellScopeDisabled.test(callingUid)) {
                throw new SecurityException("Permission denied: an API scope is off for this app in Shizuku+, so it can't start a user service");
            }
            synchronized (this) {
                return super.addUserService(conn, profileOptions(options), callingApiVersion);
            }
        }
    }

    @Override
    public int removeUserService(moe.shizuku.server.IShizukuServiceConnection conn, Bundle options) {
        return super.removeUserService(conn, profileOptions(options));
    }

    // The shared API keys records by package plus tag (defaulting to the class name).
    // Build a separate key space for each profile for bind, peek, unbind, and removal.
    static String profileTag(String profile, String className, String tag) {
        return profile + "/" + (tag == null ? className : tag);
    }

    private static Bundle profileOptions(Bundle options) {
        ComponentName component = java.util.Objects.requireNonNull(
                options.getParcelable(ShizukuApiConstants.USER_SERVICE_ARG_COMPONENT), "component is null");
        Bundle copy = new Bundle(options);
        copy.putString(ShizukuApiConstants.USER_SERVICE_ARG_TAG, profileTag(
                ShizukuConfigManager.profileKey(UserHandleCompat.getUserId(Binder.getCallingUid())), component.getClassName(),
                options.getString(ShizukuApiConstants.USER_SERVICE_ARG_TAG)));
        return copy;
    }

    @Override
    public synchronized String getUserServiceStartCmd(
            UserServiceRecord record, String key, String token, String packageName,
            String classname, String processNameSuffix, int callingUid, boolean use32Bits, boolean debug) {

        // The shared executor can pick up a launch after the record has been removed.
        if (!apkChangedListeners.containsKey(record)) return "exit 0";
        // A client that doesn't name its process passes no suffix (null). The Kotlin starter below
        // can't take null, and with R8's null checks stripped it crashed in CharSequence.length()
        // instead of starting the service (seen from Duo Fold Live). Upstream ended up with the
        // literal "pkg:null"; a short "p" suffix keeps the process name sensible.
        if (processNameSuffix == null || processNameSuffix.isEmpty()) processNameSuffix = "p";
        if (token == null) token = "";

        String appProcess = "/system/bin/app_process";
        if (use32Bits && new File("/system/bin/app_process32").exists()) {
            appProcess = "/system/bin/app_process32";
        }
        return ServiceStarter.commandForUserService(
                appProcess,
                ShizukuService.getManagerApplicationInfo().sourceDir,
                token, packageName, classname, processNameSuffix, callingUid, debug,
                ServerConstants.MANAGER_APPLICATION_ID);
    }

    @Override
    public synchronized void onUserServiceRecordCreated(UserServiceRecord record, PackageInfo packageInfo) {
        super.onUserServiceRecordCreated(record, packageInfo);
        owners.put(record, new LaunchOwner(ShizukuConfigManager.profileKey(record.userId), packageInfo.applicationInfo.uid));

        String packageName = packageInfo.packageName;
        ApkChangedListener listener = new ApkChangedListener() {
            @Override
            public void onApkChanged() {
                PackageInfo pi = Android17Compat.getPackageInfo(packageName, 0, record.userId);
                String newSourceDir = pi != null && pi.applicationInfo != null ? pi.applicationInfo.sourceDir : null;

                if (newSourceDir == null) {
                    LOGGER.v("remove record %s because package %s has been removed", record.token, packageName);
                    record.removeSelf();
                } else {
                    LOGGER.v("update apk listener for record %s since package %s is upgrading", record.token, packageName);
                    ApkChangedObservers.stop(this);
                    ApkChangedObservers.start(newSourceDir, this);
                }
            }
        };

        ApkChangedObservers.start(packageInfo.applicationInfo.sourceDir, listener);
        apkChangedListeners.put(record, listener);
    }

    synchronized int uidForLaunchToken(String token) {
        if (token == null || token.isEmpty()) return -1;
        for (Map.Entry<UserServiceRecord, LaunchOwner> entry : owners.entrySet()) {
            UserServiceRecord record = entry.getKey();
            if (token.equals(record.token)) {
                LaunchOwner owner = entry.getValue();
                if (!owner.profile.equals(ShizukuConfigManager.profileKey(record.userId))) return -1;
                PackageInfo current = Android17Compat.getPackageInfo(record.packageName, 0, record.userId);
                return ShizukuConfigManager.isInstalledUnderUid(current, owner.uid) ? owner.uid : -1;
            }
        }
        return -1;
    }

    synchronized void removeProfileServices(String packageName, int userId) {
        for (UserServiceRecord record : new ArrayList<>(apkChangedListeners.keySet())) {
            if (record.userId == userId && record.packageName.equals(packageName)) record.removeSelf();
        }
    }

    @Override
    public synchronized void onUserServiceRecordRemoved(UserServiceRecord record) {
        super.onUserServiceRecordRemoved(record);
        owners.remove(record);
        ApkChangedListener listener = apkChangedListeners.get(record);
        if (listener != null) {
            ApkChangedObservers.stop(listener);
            apkChangedListeners.remove(record);
        }
    }
}
