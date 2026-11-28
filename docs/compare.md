# How Shizuku+ compares

Shizuku+ sits in a busy neighborhood. This page puts it next to the projects around it, in both directions: what we have that they don't, and what they have that we don't. It was written on 2026-11-28 from public repositories and our own code. For how Shizuku+ differs from stock Shizuku under the hood, see [comparison_shizuku_vs_plus.md](comparison_shizuku_vs_plus.md). For how finished each of our features is, see [feature-status.md](feature-status.md).

These are other people's projects, and most of them are better at some things than we are. Where I couldn't confirm a claim, it says "unverified". Test counts are files under test directories, counted on 2026-11-28, so they're rough and not comparable as quality. Please correct me if I've got something wrong.

## Two kinds of project

- **Managers and forks** run the privileged service itself: RikkaApps/Shizuku, thedjchi/Shizuku, ShizukuX and Shizuku+. They compete for the same job.
- **Apps that use Shizuku** (InstallerX-Revived, aShell You, Canta) are not alternatives to us. They are consumers: you install one of the managers above and these apps ask it for privileges. I compare only what is real: what they need from us, and what we can learn from how they work.

## RikkaApps/Shizuku (stock)

https://github.com/RikkaApps/Shizuku

The original, and the thing every other project here is built on. Its API is the reason any of this works. Its last code push was in June 2025, so new Android versions are mostly handled by forks now.

**What Shizuku+ has that stock doesn't**
- A Service Doctor that diagnoses why the service won't start and offers fixes.
- A Watchdog that restarts the service, including after an OEM "sleeping apps" freeze.
- Per-app API scopes, and risky APIs for other apps that stay off until you enable them.
- Dhizuku Mode (Device Owner), a Root Compatibility Hub and SU Bridge, and extra Plus APIs (see [feature-status.md](feature-status.md) for which are experimental).
- Start on boot and a TCP mode that survives a restart, in the stable app (stock needs a computer after every boot unless you have root; this comes from the thedjchi fork below).
- Android 16/17 compatibility work, a built-in activity log, and a Material 3 Expressive UI.

**What stock has that we don't**
- A much smaller surface. Less code means fewer ways to break; our extra features are also extra things to maintain.
- The canonical API and the trust that comes with being the original. We are not affiliated with it.
- Years of use across a huge number of devices. Stock has far more users than we do, and so more real-world testing.
- Stock is clear about what it won't do. Device Owner was declined upstream because its permissions are too limited for what Shizuku needs ([#91](https://github.com/RikkaApps/Shizuku/issues/91), [#399](https://github.com/RikkaApps/Shizuku/issues/399)), and I think that's a fair position. Dhizuku Mode is our choice to go the other way, and it has real costs (see feature-status).

**Process.** Stock's only workflow builds the signed release APK; I didn't find a lint or test step, and no test sources in the repo. Its bug report form is strict: it asks you to confirm an official download, no virtual environment or broken ROM, and no Xposed. We could borrow that, because our form has no start-mode field and no ROM/Xposed checkbox.

## thedjchi/Shizuku

https://github.com/thedjchi/Shizuku

Our base. Shizuku+ builds on version 13.7.0 of this fork, and I'm grateful for it. Their README says maintenance is paused; the last commit I saw after 13.7.0 (2026-07-15) only updates the README. By version and date there are no stability fixes in their repository that we are missing, though that is a comparison by version, not a full diff (GitHub can't compare the two, as ours isn't in their fork network).

**What Shizuku+ has that they don't**
- The stock list above, apart from start on boot, TCP mode and the watchdog, which this fork already had.
- Service Doctor, per-app scopes, the Plus APIs, Dhizuku Mode and a much larger UI rework.
- Continued development: this fork is paused.

**What they have that we don't**
- Stealth mode (beta) to hide the manager from apps that refuse to work while Shizuku is installed. For us this is only an open question ([#339](https://github.com/thejaustin/ShizukuPlus/issues/339), [#469](https://github.com/thejaustin/ShizukuPlus/issues/469)).
- A small, focused scope, and a wiki with troubleshooting steps. Their issue config links the wiki, and they label by module (pairing, autostart, TCP mode, watchdog).
- Build provenance attestation in CI (artifact attestation). We don't do that yet. I saw it in their workflow; I haven't checked it end to end.
- Reproducible builds are claimed in their README. Unverified on my side; we don't claim it.
- Fixes proposed in their tracker for boot and wireless problems (pull requests [#244](https://github.com/thedjchi/Shizuku/pull/244), #247 and #248, closed without merging) (for example a stale TCP port after reboot, and auto-disable USB debugging not firing after a reboot). The first is partly handled by us and the second isn't yet. See "Boot" in the roadmap on [feature-status.md](feature-status.md).

## qianyumeng0228/ShizukuX family

https://github.com/qianyumeng0228/ShizukuX

ShizukuX describes itself as derived from Shizuku+: a renamed continuation of an earlier copy of this project, localized for Chinese-speaking users and maintained separately. It is Apache 2.0 like us. I'm only describing its public README; I haven't run it. I did not look at other forks in the family in depth.

**What Shizuku+ has that they don't**
- A fuller Service Doctor with graded assistance levels (ShizukuX has a basic service-diagnosis feature), and the written privacy and backup details in [PRIVACY.md](PRIVACY.md).

**What they have that we don't**
- Features in their README that we don't have: a per-app network firewall (ours is only a request, [#660](https://github.com/thejaustin/ShizukuPlus/issues/660)), per-app hide with several detection signals, per-app autostart control, an ADB module system with a store (we don't have one; [#363](https://github.com/thejaustin/ShizukuPlus/issues/363) is a related request about loading third-party plugins), an embedded terminal, and a Wi-Fi password viewer. I haven't verified how well these work. The Wi-Fi password viewer in particular reads secrets, which is why I'd want a threat model first.
- A lot of translations (many README languages).
- Process, and this is where they're ahead of us:
  - Detekt and Android lint run on pull requests; a deliberately narrow detekt ruleset so an older codebase can still pass.
  - Around 45 files under test directories (20 test classes), including database tests.
  - A step that verifies JNI symbols survived R8 shrinking.
  - A static pre-push check with 24 items, and a versioned pre-release checklist with an on-device evidence entry.
  - A `CONTRIBUTING.md` that asks for an issue first, one fix per pull request, and a commit subject format.

## wxxsfxyzm/InstallerX-Revived

https://github.com/wxxsfxyzm/InstallerX-Revived

An app installer, not a Shizuku manager. It uses Root, Shizuku, Dhizuku or nothing as its "authorizer". So it is a consumer of what we provide: with Shizuku+ it can use the Shizuku path, and with Dhizuku Mode the Dhizuku path (it is limited to what Device Owner allows, e.g. silent install). Their tracker has an open request for automatic switching between Shizuku and Dhizuku ([#736](https://github.com/wxxsfxyzm/InstallerX-Revived/issues/736)). I haven't tested InstallerX-Revived against Dhizuku Mode.

**What we have that they don't.** They don't run a privileged service, so there's nothing to compare there. We do run one.

**What they have that we don't**
- A very good example of an Expressive Material 3 UI for a single task. One detail from their tracker I like: a Retry button on the "Shizuku service is not running" dialog ([#858](https://github.com/wxxsfxyzm/InstallerX-Revived/issues/858)). We could do the same.
- Process. Their pull request check runs format checking, then unit tests, then builds a preview APK, in order, with a read-only build cache on PRs so a pull request can't poison it. They have about 97 files under test directories (51 test classes), CodeQL, Renovate, and release channels (Stable, Unstable, Preview). `CONTRIBUTING.md` asks for the formatter to pass and for the pull request to name the test device and Android version.
- Documentation: a separate site and many README languages.

## aShell You

https://github.com/DP-Hridayan/aShellYou

A shell app: it runs ADB, root and shell commands, on the device or others over OTG or wireless, and lists Shizuku as a supported backend. It is a consumer of Shizuku, and the README here credits it as inspiration for our terminal and snippet features. The two use different licenses (GPL-3.0 for aShell You, Apache 2.0 for us). Its CI runs unit tests, a detekt audit and CodeQL.

**What we have that they don't.** The service itself, and the Doctor and Watchdog. Our terminal is a small part of the app, not the product.

**What they have that we don't**
- A dedicated, much fuller shell experience: scrcpy mirroring, fastboot over OTG and wireless connections to other devices, from their README.
- A polished Material You interface and a documented website and wiki.
- A reproducible-build badge (via a third-party tracker, shown on their README). Not verified by me.

## samolego/Canta

https://github.com/samolego/Canta

A debloater: it uninstalls apps without root, using Shizuku, and mentions the thedjchi fork for Android 16. A consumer, not a competitor. Their maintainer declined support for another provider ([#194](https://github.com/samolego/Canta/issues/194), closed as not planned), and I think that's reasonable. In our tracker, Canta with Dhizuku Mode comes up in [#680](https://github.com/thejaustin/ShizukuPlus/issues/680). Use Canta with the Shizuku path.

**What we have that they don't.** We run the service Canta needs; Canta doesn't.

**What they have that we don't**
- A focused tool with a recommendation list from the Universal Debloat List and a browser version.
- Clear release hygiene: nightly builds with SHA-256 sums, draft releases, a published signing-certificate fingerprint in the README, and tests in the PR check (about 41 files under test directories). One thing we'd handle differently: their build workflow grants broad write permissions, which we try to keep narrow.

## Process: how we stand

This is the part where I'd rather be plain. What we run today:

- **Pull request check:** formatting (Spotless), Android lint and a debug build.
- **Main build workflow:** JVM unit tests for the manager, server and database modules (about 35 files under test directories in total, run as one step; two Robolectric suites run only in CI), instrumented JNI and screen smoke tests on an emulator, and a separate workflow that runs the R8-minified release build on an emulator so a missing keep rule crashes in CI before it crashes for you.
- **Secret scanning** (Gitleaks and TruffleHog), Dependabot, a CODEOWNERS file, a pre-push guard script, and bot workflows for labelling, needs-info reminders and syncing crash reports.

What we lack, compared to the others above:

- Unit tests aren't part of the pull request check; they run in the main build workflow instead. So a pull request can go green on lint and a build without running tests.
- Detekt is configured in the build but isn't run in CI, and it isn't clean yet, so it can't gate anything. ShizukuX's narrow ruleset is a good model.
- Our check for R8 problems is an emulator smoke test, not ShizukuX's JNI-symbol check. They might catch different things. I haven't compared them.
- No published checksums per release and no build provenance attestation.
- Far fewer test files than InstallerX-Revived (about 98).

These are open items on [feature-status.md](feature-status.md) under Roadmap.

## Unverified claims on this page

- Reproducible builds for thedjchi/Shizuku and aShell You (their README claims only).
- The thedjchi provenance attestation was read in a workflow file, not tested.
- How ShizukuX tracks upstream today, and whether its features work.
- Counts of test files for other projects (about 98, 49, 38): counted from their repositories on 2026-11-28; they change.
- Whether any of these projects have branch protection (not visible from outside).
- No testing of InstallerX-Revived, aShell You or Canta with Shizuku+ was done for this page.
