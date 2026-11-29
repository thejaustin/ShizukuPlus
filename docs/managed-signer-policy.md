# Managed client signer policy

Official ShizukuPlus builds ship with an empty signer policy. On those builds a signing certificate grants no automatic client access. Android apps use the usual Shizuku permission dialog and the user can revoke a grant.

A distributor building ShizukuPlus for devices it manages can supply the Gradle project property `shizukuManagedSignerSha256`. Set its value to the SHA-256 digest of a dedicated managed client's APK signing certificate, as 64 lowercase hex characters. Separate multiple digests with commas and no whitespace. Omit the property to build without managed grants. Gradle rejects malformed entries.

Obtain the certificate digest from the signed client APK with `apksigner verify --print-certs client.apk` and verify it against the distributor's signing records. Pass the digest through the managed release job, for example:

```sh
./gradlew "-PshizukuManagedSignerSha256=$MANAGED_CLIENT_CERT_SHA256" :manager:assembleRelease
```

On Android 9 and later, an app signed with a configured key receives persistent Shizuku client access. This applies to every app that key signs and every package sharing its Android UID. Shizuku grants access at the server's privilege level, including root on a rooted server. Use a dedicated client key. A managed grant takes precedence over a denial or revocation while that signing certificate is trusted. Managed client keys confer no manager identity. Both manager flavors must be signed like the manager APK that started the server.

The policy is part of the signed build. A fleet profile, broadcast or client cannot add certificates at runtime. To remove a certificate, rebuild and deploy the manager with the updated policy, restart the server, and review any ordinary grants and Android runtime permissions that the app holds separately.
