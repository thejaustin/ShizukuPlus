package rikka.shizuku.server;

import android.content.pm.UserInfo;

/** Tells profiles (work, clone, private, Secure Folder) from full users someone switches to. */
final class ProfileUsers {

    private static final int NO_PROFILE_GROUP_ID = -10000;

    private ProfileUsers() {
    }

    /**
     * Whether {@code user} runs beside its parent, on the same screen. The manager in the main user
     * can then ask on behalf of its apps, so no copy of the manager is needed there.
     */
    static boolean isProfile(UserInfo user) {
        return user != null && isProfile(user.id, stringField(user, "userType"), intField(user, "profileGroupId", NO_PROFILE_GROUP_ID),
                intField(user, "flags", 0));
    }

    static boolean isProfile(int id, String userType, int profileGroupId, int flags) {
        if (id == 0) return false;
        // Android 11+. OEM types (Samsung's, for one) don't all use this prefix, hence the group id.
        if (userType != null && userType.startsWith("android.os.usertype.profile.")) return true;
        if (profileGroupId != NO_PROFILE_GROUP_ID && profileGroupId != id) return true;
        return (flags & 0x20 /* UserInfo.FLAG_MANAGED_PROFILE */) != 0;
    }

    private static String stringField(UserInfo user, String name) {
        try {
            return (String) UserInfo.class.getField(name).get(user);
        } catch (ReflectiveOperationException | ClassCastException e) {
            return null;
        }
    }

    private static int intField(UserInfo user, String name, int fallback) {
        try {
            return UserInfo.class.getField(name).getInt(user);
        } catch (ReflectiveOperationException | IllegalArgumentException e) {
            return fallback;
        }
    }
}
