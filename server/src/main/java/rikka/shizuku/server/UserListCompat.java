package rikka.shizuku.server;

import android.content.pm.UserInfo;
import android.os.Build;
import android.os.IUserManager;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import rikka.hidden.compat.util.SystemServiceBinder;
import rikka.shizuku.server.util.Logger;

/**
 * The list of users, whichever shape {@code IUserManager.getUsers} has on this Android (#728).
 *
 * <p>{@code dev.rikka.hidden:compat}'s {@code UserManagerApis.getUsers} calls the three-argument
 * {@code getUsers(excludePartial, excludeDying, excludePreCreated)} on every API 30+ device. An
 * Android whose framework only has the one-argument {@code getUsers(excludeDying)} (AOSP tag
 * android-17.0.0_r1, {@code core/java/android/os/IUserManager.aidl}) answers that call with a
 * {@link NoSuchMethodError}, which {@code getUserIdsNoThrow} swallows into {@code [0]}: the server
 * then looks at user 0 only. This tries the form the running API level is documented with first and
 * the other second, and remembers the one that worked. It never widens what is listed: the same
 * users come back, from the same caller (the Shizuku server's own shell uid), through the same
 * {@code IUserManager}.
 *
 * <p>Errors other than a missing method (a dead user service, a {@link RemoteException}) are not
 * retried with the other form; they surface as before, and the no-throw lookups answer {@code [0]}
 * exactly as compat did.
 */
public final class UserListCompat {

    private static final Logger LOGGER = new Logger("UserListCompat");

    // The same lookup compat's Services makes: in the manager the binder goes through the
    // ShizukuBinderWrapper listener ShizukuSystemApis installs, in the server it is direct.
    private static final SystemServiceBinder<IUserManager> USER_MANAGER =
            new SystemServiceBinder<>("user", IUserManager.Stub::asInterface);

    static final int UNKNOWN = 0;
    static final int THREE_ARGS = 1;
    static final int ONE_ARG = 2;

    // Which getUsers the running framework has; UNKNOWN until the first call finds out.
    private static volatile int variant = UNKNOWN;
    private static volatile boolean failureLogged;

    /** {@link Build.VERSION#SDK_INT}, a field so tests can stand in another Android. */
    @VisibleForTesting
    static int sdkInt = Build.VERSION.SDK_INT;

    private UserListCompat() {
    }

    @NonNull
    public static List<UserInfo> getUsers(boolean excludePartial, boolean excludeDying, boolean excludePreCreated)
            throws RemoteException {
        IUserManager um = USER_MANAGER.get();
        if (um == null) {
            throw new RemoteException("user service is not available");
        }
        return getUsers(um, excludePartial, excludeDying, excludePreCreated);
    }

    /** Every user's id; {@code [0]} when the list cannot be read at all (as compat answered). */
    @NonNull
    public static Collection<Integer> getUserIdsNoThrow() {
        IUserManager um;
        try {
            um = USER_MANAGER.get();
        } catch (Throwable tr) {
            um = null;
        }
        return getUserIdsNoThrow(um, true, true, true);
    }

    @VisibleForTesting
    @NonNull
    static Collection<Integer> getUserIdsNoThrow(IUserManager um, boolean excludePartial, boolean excludeDying, boolean excludePreCreated) {
        // A plain JDK set: android.util.ArraySet is a no-op stub in JVM unit tests.
        Set<Integer> result = new LinkedHashSet<>();
        try {
            if (um == null) {
                throw new RemoteException("user service is not available");
            }
            for (UserInfo it : getUsers(um, excludePartial, excludeDying, excludePreCreated)) {
                result.add(it.id);
            }
        } catch (Throwable tr) {
            logFailure(tr);
            result.add(0);
        }
        // A framework that answers no users at all is as unreadable as one that fails: user 0 exists.
        if (result.isEmpty()) {
            result.add(0);
        }
        return result;
    }

    @VisibleForTesting
    @NonNull
    static List<UserInfo> getUsers(@NonNull IUserManager um, boolean excludePartial, boolean excludeDying, boolean excludePreCreated)
            throws RemoteException {
        int known = variant;
        if (known != UNKNOWN) {
            return call(um, known, excludePartial, excludeDying, excludePreCreated);
        }

        // The form this API level is documented with first: API 30 up to Android 16 have three
        // arguments, Android 17 (API 37) and everything before API 30 have one.
        int expected = sdkInt >= 30 && sdkInt < 37 ? THREE_ARGS : ONE_ARG;
        int other = expected == THREE_ARGS ? ONE_ARG : THREE_ARGS;
        IncompatibleClassChangeError missing = null;
        for (int candidate : new int[]{expected, other}) {
            try {
                List<UserInfo> list = call(um, candidate, excludePartial, excludeDying, excludePreCreated);
                variant = candidate;
                if (candidate != expected) {
                    LOGGER.w("IUserManager.getUsers has the %s form on API %d; using it",
                            candidate == ONE_ARG ? "one-argument" : "three-argument", sdkInt);
                }
                return list;
            } catch (IncompatibleClassChangeError e) {
                // NoSuchMethodError or AbstractMethodError: this framework has no such method.
                missing = e;
            }
        }
        throw missing;
    }

    private static List<UserInfo> call(IUserManager um, int form, boolean excludePartial, boolean excludeDying, boolean excludePreCreated)
            throws RemoteException {
        List<UserInfo> list;
        if (form == THREE_ARGS) {
            list = um.getUsers(excludePartial, excludeDying, excludePreCreated);
        } else {
            // This form cannot exclude partial or pre-created users itself.
            list = withoutExcluded(um.getUsers(excludeDying), excludePartial, excludePreCreated);
        }
        return list != null ? list : Collections.<UserInfo>emptyList();
    }

    /**
     * The list without partial and pre-created users, when the caller asked to exclude them and
     * the form called could not. {@code UserInfo.partial} and {@code UserInfo.preCreated} are public
     * fields on API 30+ but not in the hidden-api stub, so they are read reflectively; a field this
     * Android lacks counts as false.
     */
    @VisibleForTesting
    @NonNull
    static List<UserInfo> withoutExcluded(List<UserInfo> list, boolean excludePartial, boolean excludePreCreated) {
        if (list == null) return Collections.emptyList();
        if (!excludePartial && !excludePreCreated) return list;
        List<UserInfo> kept = new ArrayList<>(list.size());
        for (UserInfo ui : list) {
            if (ui == null) continue;
            if (excludePartial && booleanField(ui, "partial")) continue;
            if (excludePreCreated && booleanField(ui, "preCreated")) continue;
            kept.add(ui);
        }
        return kept;
    }

    private static boolean booleanField(UserInfo ui, String name) {
        try {
            Field f = ui.getClass().getField(name);
            return f.getType() == boolean.class && f.getBoolean(ui);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private static void logFailure(Throwable tr) {
        // Once: this runs on every binder push and every grant reconcile.
        if (failureLogged) return;
        failureLogged = true;
        LOGGER.e(tr, "cannot list users on API %d; only user 0 will be served", sdkInt);
    }

    @VisibleForTesting
    static void resetForTesting() {
        variant = UNKNOWN;
        failureLogged = false;
        sdkInt = Build.VERSION.SDK_INT;
    }
}
