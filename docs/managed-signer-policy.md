# Client signer policies

ShizukuPlus starts with no enrolled client certificates. In the manager, the user can enroll the current SHA-256 signing certificate of an app for their Android profile. All apps signed by an enrolled certificate in that profile can request Shizuku access without a per-app prompt. All current signers of every package sharing the UID must be enrolled.

The manager stores enrollments in its private no-backup directory. After each server restart, runtime signer grants remain off until the authenticated manager for that profile sends its saved list. Each decision verifies current signer and package ownership. Once the server acknowledges removal, subsequent API calls from that certificate need another grant, including calls from clients already connected. The server stops affected client packages and tears down their user services in the relevant profile. An independent per-app, Android runtime, or managed-build grant can still authorize the same app. Previously admitted commands or launches may already be executing when consent is revoked. A new user-service process checks its launch token with the server before loading client code.

The running server retains the last policy it received while the manager is disconnected, including if Android kills the manager or its app data is cleared. An offline policy change takes effect on synchronization. To withdraw access immediately, revoke while connected and confirm synchronization, or stop and restart the server. A fresh server starts with an empty runtime policy.

Only the authenticated manager flavor whose APK started the server can synchronize enrollments. Each request uses the calling profile's immutable Android serial number and user ID. Copying manager preferences or restoring a settings backup cannot enroll a certificate. Runtime enrollment grants ordinary client access and does not confer manager identity.

## Managed distributions

A distributor building ShizukuPlus for devices it manages can supply the Gradle project property `shizukuManagedSignerSha256`. Set its value to the SHA-256 digest of a dedicated managed client's APK signing certificate, as 64 lowercase hex characters. Separate multiple digests with commas and no whitespace. Omit the property to build without managed grants. Gradle rejects malformed entries.

Obtain the certificate digest from the signed client APK with `apksigner verify --print-certs client.apk` and verify it against the distributor's signing records. Pass the digest through the managed release job, for example:

```sh
./gradlew "-PshizukuManagedSignerSha256=$MANAGED_CLIENT_CERT_SHA256" :manager:assembleRelease
```

On Android 9 and later, an app signed with a configured key receives persistent Shizuku client access. For a shared Android UID, every current signer of every installed package under that UID must be configured. Shizuku grants access at the server's privilege level, including root on a rooted server. Use a dedicated client key. A managed grant takes precedence over a denial or revocation while that signing certificate is trusted. Managed client keys confer no manager identity. Both manager flavors must be signed like the manager APK that started the server.

The managed build policy is part of the signed build. A fleet profile, broadcast or client cannot add certificates at runtime. To remove a certificate, rebuild and deploy the manager with the updated policy, restart the server, and review any ordinary grants and Android runtime permissions that the app holds separately.


## Release repository for managed Drop-In builds

The official build checks `thejaustin/ShizukuPlus` for updates. To build a Drop-In APK from the same source for an existing managed signing identity, supply `-PshizukuReleaseRepository=frdminc/ShizukuPlus` to Gradle (or set `ORG_GRADLE_PROJECT_shizukuReleaseRepository` to that slug in the build job). Continue signing the APK with the existing fleet manager key. This property chooses the release repository only. Signing material stays in the existing release job.

The APK checks that repository’s releases API and Atom feed, opens its release pages, and verifies downloads against the selected release’s checksum. Publish the Drop-In asset with the official name `Shizuku+-Drop-In-<tag>.apk`. A different signing identity requires manual migration. Changing the repository setting does not bypass Android’s update-signature checks.
