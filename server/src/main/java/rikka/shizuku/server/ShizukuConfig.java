package rikka.shizuku.server;

import androidx.annotation.NonNull;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ShizukuConfig {

    public static final int LATEST_VERSION = 2;

    @SerializedName("version")
    public int version = LATEST_VERSION;

    @SerializedName("packages")
    public List<PackageEntry> packages = new ArrayList<>();

    // Set to true after the one-time permission-grant backfill (migratePermissionGrants) completes.
    // Skipped on subsequent server starts so manual pm-revoke calls are not silently overridden.
    @SerializedName("permGrantMigrationDone")
    public boolean permGrantMigrationDone = false;

    // "package|permission" pairs the root auto-grant bridge has already granted once. They are never
    // re-granted, so a manual `pm revoke` survives server restarts (#571).
    @SerializedName("autoGrantedPermissions")
    public List<String> autoGrantedPermissions = new ArrayList<>();

    // Security state the manager pushed (ShizukuService.PERSISTED_FEATURES / PERSISTED_SETTINGS):
    // the Binder Firewall switch, the two "unrestricted" developer options, the per-app API scopes
    // and the firewall's blocked descriptors. Kept here so a server started at boot or by the
    // watchdog enforces them before the manager has connected. Null in a file written before they
    // were stored; a build that does not know them ignores them.
    @SerializedName("securityFeatures")
    public Map<String, Boolean> securityFeatures;

    @SerializedName("securitySettings")
    public Map<String, String> securitySettings;

    public static class PackageEntry extends ConfigPackageEntry {

        @SerializedName("uid")
        public final int uid;

        @SerializedName("flags")
        public int flags;

        @SerializedName("packages")
        public List<String> packages;

        public PackageEntry(int uid, int flags) {
            this.uid = uid;
            this.flags = flags;
            this.packages = new ArrayList<>();
        }

        @Override
        public boolean isAllowed() {
            return (flags & ConfigManager.FLAG_ALLOWED) != 0;
        }

        @Override
        public boolean isDenied() {
            return (flags & ConfigManager.FLAG_DENIED) != 0;
        }
    }

    public ShizukuConfig() {
    }

    public ShizukuConfig(@NonNull List<PackageEntry> packages) {
        this.version = LATEST_VERSION;
        this.packages = packages;
    }
}
