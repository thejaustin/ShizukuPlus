# Migrate a ShizukuTendCF installation

There are two signing identities to check. Android uses the **manager APK signer** to decide whether the new manager can replace the installed manager. Shizuku uses an enrolled **client APK signer** to decide which client apps receive access. Enrolling the client signer does not affect Android's manager update check.

## Choose how to distribute the manager

The published standard ShizukuTendCF 13.7.0.r2895 and Shizuku+ 13.7.0.r3460 APKs both declare `af.shizuku.plus.api`. The Drop-In builds used by fleets declare `moe.shizuku.privileged.api`. The same certificate difference was verified on both flavours.

| Published APKs (standard and Drop-In) | Manager certificate SHA-256 |
| --- | --- |
| ShizukuTendCF r2895 | `18a40a45fb5919eec915049231ea5bbc6bf1ec5d7d7cd1b70409a000091ce431` |
| Shizuku+ r3460 | `317c5ecad91285fc0f3cfd2c91775825d57541a6db253e94b15413264d055b80` |

None of the four checked APKs contains an APK signing lineage linking these identities. Verify package ID, version code and signer of the particular installed and target APKs before each rollout, including Drop-In and Compat packages.

1. To preserve the installed manager and its data, build ShizukuPlus from the upstream source with the existing TendCF release signing identity. Keep the existing package ID and satisfy Android's version requirements. Use `-PshizukuReleaseRepository=OWNER/REPOSITORY` when building the Drop-In flavour and deliver subsequent builds through that repository's releases. Verify the final APK certificate before changing the fleet's repository or asset pattern. The official release feed serves APKs signed by the upstream maintainer.
2. To use an official release with a different signer, plan an attended replacement on one canary. Verify the new APK and recovery access, retain the known-good old APK, and record nonsecret settings and package grants before uninstalling. Uninstall clears local state. Recreate authorization, ADB pairing where needed, fleet access consent, and signer enrollment on the new installation. A rollback across those signing identities also requires replacement and reprovisioning.

## Canary acceptance

Check that the client requests the expected Shizuku permission and that its installed production signing certificate matches your enrollment. In the manager enable fleet administration if provisioning requires it, then enroll the client certificate as described in [Use one signing key for your own Shizuku clients](enroll-app-signer.md). Preserve previously recorded ADB consent decisions and device-specific network restrictions.

An in-place upgrade preserves eligible application data, but fleet administration still needs local opt-in on the first Plus install. Deployments that already require clean reinstalls on specific devices must retain those exceptions and re-enroll afterward.

Verify the installed manager and running server versions and the updater's source. Test profile application and its result, authenticated headless status/start/stop, the client obtaining access without a per-app prompt, rejection of an unrelated signer, revocation, reboot recovery, and recovery from a locked device. Repeat on each supported Android profile and manager flavour. Capture the results before changing the fleet's distribution selector. Retire the separate source fork once the upstream release and canaries meet these requirements and the rollback artifact has been retained.
