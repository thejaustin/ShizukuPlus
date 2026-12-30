package rikka.shizuku.server;

import android.content.pm.PackageInfo;
import android.util.ArrayMap;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import af.shizuku.starter.ServiceStarter;
import af.shizuku.common.compat.Android17Compat;
import af.shizuku.common.util.UserHandleCompat;

public class ShizukuUserServiceManager extends UserServiceManager {

    private final Map<UserServiceRecord, ApkChangedListener> apkChangedListeners = new ArrayMap<>();
    private final Set<String> activeTokens = new HashSet<>();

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
            return super.addUserService(conn, options, callingApiVersion);
        }
    }

    @Override
    public String getUserServiceStartCmd(
            UserServiceRecord record, String key, String token, String packageName,
            String classname, String processNameSuffix, int callingUid, boolean use32Bits, boolean debug) {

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

    public boolean isLaunchTokenActive(String token) {
        if (token == null || token.isEmpty()) return false;
        synchronized (this) {
            return activeTokens.contains(token);
        }
    }

    @Override
    public void onUserServiceRecordCreated(UserServiceRecord record, PackageInfo packageInfo) {
        super.onUserServiceRecordCreated(record, packageInfo);
        if (record.token != null) {
            activeTokens.add(record.token);
        }

        String packageName = packageInfo.packageName;
        ApkChangedListener listener = new ApkChangedListener() {
            @Override
            public void onApkChanged() {
                String newSourceDir = null;

                for (int userId : UserListCompat.getUserIdsNoThrow()) {
                    PackageInfo pi = Android17Compat.getPackageInfo(packageName, 0, userId);
                    if (pi != null && pi.applicationInfo != null && pi.applicationInfo.sourceDir != null) {
                        newSourceDir = pi.applicationInfo.sourceDir;
                        break;
                    }
                }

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

    @Override
    public void onUserServiceRecordRemoved(UserServiceRecord record) {
        super.onUserServiceRecordRemoved(record);
        if (record.token != null) {
            activeTokens.remove(record.token);
        }
        ApkChangedListener listener = apkChangedListeners.get(record);
        if (listener != null) {
            ApkChangedObservers.stop(listener);
            apkChangedListeners.remove(record);
        }
    }
}
