# Feature status

This page says how far along each part of Shizuku+ really is, so you don't have to guess from the feature list. It was written on 2026-11-28 against `master` and the pre-release 13.7.0.r3459. It will drift, so check the date.

I'd rather under-promise here. If something only works on the phones I've been able to test, the row says so. If I haven't checked a claim against the code or an issue, it says "unverified".

## The levels

| Level | What it means |
|---|---|
| Stable | Works in normal use, no open bug that I know breaks it. |
| Works with known gaps | Works, but there is a documented hole or a device it misbehaves on. |
| Experimental (off by default) | Lives under Settings, Experimental features. Off until you turn it on. It may change or be removed. |
| In development | Being worked on, not released. |
| Planned | Wanted, not started. |
| Won't do | Decided against, with the reason. |

A word on "stable": stable here means few crashes, no leaks, no surprises, and safe defaults. It does not mean "has every feature". New features are postponed while I work on that (see the [Roadmap](#roadmap)).

Issue numbers link to https://github.com/thejaustin/ShizukuPlus/issues/N. The changelog is [CHANGELOG.md](../CHANGELOG.md). It still lists everything under "Unreleased", so "on master" and "in a release" are not always the same thing; I say which where I know.

## Starting and keeping the service running

| Feature | Level | What works | What doesn't / gaps | Links |
|---|---|---|---|---|
| Start with a computer (ADB) | Stable | Same as stock Shizuku. The starter uses the APK it shipped in. | None known. | |
| Start with wireless debugging (Android 11+) | Works with known gaps | Pairing, port discovery and start work on the devices I and testers have used, including Android 16/17. | Pairing is the biggest source of reports, mostly on Samsung One UI 7/8: pairing notification not detected, a false "Native Pairing Unavailable" (the JNI fix landed on master), a loop after a restart when using TCP mode, and a custom port that may not stick. These four reports are closed, but pairing is still where most new reports come from on Samsung. Please re-test on One UI 8 and tell me if it still happens. | Closed reports: [#654](https://github.com/thejaustin/ShizukuPlus/issues/654), [#666](https://github.com/thejaustin/ShizukuPlus/issues/666), [#667](https://github.com/thejaustin/ShizukuPlus/issues/667), [#668](https://github.com/thejaustin/ShizukuPlus/issues/668) |
| Start with root | Works with known gaps | Works on rooted devices. | Reports of it not starting, and a request to start as `adb root` on userdebug/eng builds. I haven't reproduced either. | [#669](https://github.com/thejaustin/ShizukuPlus/issues/669), [#676](https://github.com/thejaustin/ShizukuPlus/issues/676) |
| Start on boot | Works with known gaps | Runs in the background (not on the main thread) with a 15 second discovery window, and retries when Samsung firmware resets `adb_wifi_enabled`. Cold-boot start is **not yet verified on a device** after the latest changes. | Turning Start on boot off used to switch off the whole boot handler, so the Watchdog re-arm, automations, the USB-debugging auto-disable and the SU Bridge redeploy also stopped after a reboot. On the development branch the switch now only controls the start, and your earlier choice is kept; not yet tested on a device. A stale TCP port left in system properties can still be trusted by a couple of UI paths. | [#545](https://github.com/thejaustin/ShizukuPlus/issues/545) (closed Watchdog report) |
| Restart the service after the app updates | Stable (off by default) | Option in Startup & behavior; connected apps lose connection for a few seconds. | None known. | |
| Watchdog | Stable | In-process crash listener, a periodic WorkManager backstop and an alarm-based re-arm for when an OEM "sleeping apps" feature freezes the whole app. On for new installs, and updates keep your setting. | Alarm timing under aggressive battery saving depends on the phone. Unverified on every vendor. | Closed reports: [#415](https://github.com/thejaustin/ShizukuPlus/issues/415) |
| Service Doctor | Works with known gaps | Finds common causes (wireless debugging, battery optimization, Samsung Auto Blocker, Xiaomi/ColorOS autostart and others) and offers fixes. You choose Off, Quiet, Balanced or Active. | It only suggests for several Samsung settings; some fixes need you to flip a switch yourself. Checks for the Samsung "adb authorization timeout" family are partial. | [#656](https://github.com/thejaustin/ShizukuPlus/issues/656) |
| Device Owner restart path | In development | The code is there. | **Not yet verified on a device.** | |
| Quick Settings tile | Stable | Check and toggle the service. | None known. | |
| Start/stop from automation apps | Works with known gaps | A Tasker/Locale-style plugin (Tasker, MacroDroid) is in the app. It is off by default on new installs, so turn it on in settings; updates keep it on. | Not tested against real automation apps. | |
| Android TV | Unverified | A TV launcher activity and leanback declaration exist. | I haven't tested on a TV myself. | |

## Managing apps and permissions

| Feature | Level | What works | What doesn't / gaps | Links |
|---|---|---|---|---|
| Authorize apps (stock behavior) | Works with known gaps | Apps built for Shizuku keep working, through the Compat Hub or the Drop-In build. | A report that a manage-authorized-apps list was broken on One UI 9 is on the stock project; ours has UI bugs of its own. | |
| Per-app API scopes | Works with known gaps | Limit shell, package manager, activity manager, app ops and settings per app. | Scope enforcement bugs: [#648](https://github.com/thejaustin/ShizukuPlus/issues/648) (open) tracks bypasses reported with aShell, fixed in pre-releases and waiting for a re-test, plus an AppOps scope that may not apply. Turning off any scope blocks shell commands for that app altogether (`newProcess`, rish and user services), because a command line can't be reliably matched to one scope. The scopes are stored by the service, so they apply from the moment it starts. | [#645](https://github.com/thejaustin/ShizukuPlus/issues/645), [#648](https://github.com/thejaustin/ShizukuPlus/issues/648) |
| Safe defaults for risky APIs | Works with known gaps | Private data, SMS, contacts, location, screenshots, input and reboot are off until you enable them. | I haven't re-checked every one of these defaults recently. | [PRIVACY.md](PRIVACY.md) |
| Bulk management, sorting, swipe actions | Stable | Grant, revoke, hide several apps; sort chip; swipe actions also in the TalkBack menu. | Wider TalkBack gaps remain. | [#41](https://github.com/thejaustin/ShizukuPlus/issues/41) |
| Quick safety check | Stable (off by default) | Install source, date and certificate; optional hash lookup with your own VirusTotal/Pithus key. Settings are in Modules & Plugins → Virus scanning on the development branch. | None known. | |
| App Profiles | Unverified | Listed in the README. | I did not re-check the behavior for this page. | |
| App backup and restore | Works with known gaps | Split APKs and data to a folder you choose; freeze/unfreeze. | Other apps' private data needs the Unrestricted switch, and `/data/data/` needs root. | |
| Temporary permissions | Planned | | Requested, not started. | [#699](https://github.com/thejaustin/ShizukuPlus/issues/699) |
| Module system | Won't do (for now) | | A module/plugin system needs a threat model first. | [#363](https://github.com/thejaustin/ShizukuPlus/issues/363), [#675](https://github.com/thejaustin/ShizukuPlus/issues/675) |

## Root, Dhizuku and the SU Bridge

| Feature | Level | What works | What doesn't / gaps | Links |
|---|---|---|---|---|
| Dhizuku Mode (Device Owner) | Works with known gaps | Shizuku+ becomes Device Owner and shares it with Dhizuku apps, no root. "Activate now" runs through the running service. | **While it is Device Owner, Android blocks Secure Folder, work profiles, Private Space and Dual Messenger.** Separately, activation could wipe an existing Secure Folder ([#688](https://github.com/thejaustin/ShizukuPlus/issues/688)); a guard that refuses to activate when another user or profile exists is on master and is not yet in a release. Some Dhizuku apps (Canta, Hail) report access problems. On the development branch its settings moved to Modules & Plugins → Dhizuku. | [#688](https://github.com/thejaustin/ShizukuPlus/issues/688), [#680](https://github.com/thejaustin/ShizukuPlus/issues/680), [#670](https://github.com/thejaustin/ShizukuPlus/issues/670), [#344](https://github.com/thejaustin/ShizukuPlus/issues/344) |
| Dhizuku limited mode (Profile Owner) | Experimental (off by default) | Works next to other profiles; Dhizuku apps can hide/suspend apps, grant permissions and set restrictions. | No silent installs. Not tested next to Secure Folder on every Samsung version. | |
| Dhizuku Compat add-on | Works with known gaps | Lets apps built with an older Dhizuku library connect. | Can't be installed next to the real Dhizuku app. | [#670](https://github.com/thejaustin/ShizukuPlus/issues/670) |
| Root Compatibility Hub and SU Bridge | Works with known gaps | `su` wrapper for apps with a custom root path; common commands become real framework calls; Magisk/BusyBox mocking is off by default. | Doesn't replace `/system/bin/su`. Banking and wallet apps can flag it. Anything that truly needs root falls back to a mocked success. | [#356](https://github.com/thejaustin/ShizukuPlus/issues/356), [#199](https://github.com/thejaustin/ShizukuPlus/issues/199) |
| rish on Android 17 | Works with known gaps | rish works in most setups. | A VerifyError was reported on a Galaxy S25 Ultra. I haven't reproduced it. | [#659](https://github.com/thejaustin/ShizukuPlus/issues/659) |
| Cross-profile Shizuku | Planned | | Open question whether it stays a goal. | [#526](https://github.com/thejaustin/ShizukuPlus/issues/526) |
| AdAway integration | Won't do | | It didn't work, so I removed it. | |

## Plus APIs for developers

Experimental items are off by default and live in Settings, Experimental features. Changelog: Window tuner, System theming bridge, AI Core+, VM Manager and Continuity bridge were switched to off by default, with a one-time prompt for people who had them on.

| Feature | Level | What works | What doesn't / gaps | Links |
|---|---|---|---|---|
| Privileged storage proxy | Works with known gaps | Fast shared-storage access and read-only APK access. | Private app data is off by default; package names are validated before any `run-as` path. | |
| Network and DNS governor | Works with known gaps | Private DNS, and limiting an app's background data on metered networks. | Not a firewall: it can't block an app on Wi-Fi or in the foreground. A per-app firewall is only a request. | [#660](https://github.com/thejaustin/ShizukuPlus/issues/660) |
| Deep process control | Works with known gaps | Kill apps, set standby buckets. | Core system apps and setup state are protected and refused. | |
| Transparent shell interceptor | Works with known gaps | Routes common `pm`, `am`, `settings` commands through framework calls. | Only common commands are covered. | |
| Local ADB proxy (port 15555) | Unverified | Off by default, in Startup & behavior (not Experimental). It emulates an ADB server on port 15555. | Not re-tested for this page. | |
| `plus` CLI helper | Works with known gaps | Runs inside rish; `plus log` has privacy controls. | | |
| AICore+ automation bridge | Experimental (off by default) | Hierarchy dumps, taps and swipes through a privileged accessibility proxy. | Still being built. | |
| Intelligence Bridge (AI Core Plus) | Experimental (off by default) | Screen context for AI tools. On the development branch its settings are in Modules & Plugins → AI Core, shown once Developer options are unlocked. | **NPU scheduling is not supported.** Android 17 sets NPU priority from how important an app is right now, with no per-app setting. An earlier stub reported success without doing anything, and it was removed. | [#633](https://github.com/thejaustin/ShizukuPlus/issues/633) |
| Modules & Plugins hub, Sentry plugin | Experimental (off by default), development branch only | One screen for the optional plugins and the built-in modules (AI Core, Dhizuku, Virus scanning), shown in Settings, the navigation bar or on Home as you choose. Crash reporting moved out of the app into a signed Sentry plugin. | Only the official Sentry plugin can load for now. Not yet tested on a device end to end. | |
| VM Manager | Experimental (off by default) | AVF virtual machines on devices whose firmware supports AVF. | Needs AVF in the firmware. Per-app isolated VMs were removed. | [#634](https://github.com/thejaustin/ShizukuPlus/issues/634) |
| Window tuner | Experimental (off by default) | Free-form resizing, Bubble Bar, keeping overlays alive. | Per-app control was removed and may come back. | [#635](https://github.com/thejaustin/ShizukuPlus/issues/635) |
| System Theming Bridge | Experimental (off by default) | Overlay transactions for rootless theming. | Hex Installer theming is still reported as not working. | [#533](https://github.com/thejaustin/ShizukuPlus/issues/533), [#143](https://github.com/thejaustin/ShizukuPlus/issues/143) |
| Device Spoofing | Experimental (off by default) | Present a different device identity. | Can upset apps that check identity. | |
| Continuity Bridge | Experimental (off by default) | State and task handoff between Shizuku+ devices. | Still being built. | |
| Per-app Plus enhancements, Enhanced DPM, "Plus upgrade" badge | Planned | | Removed because they weren't backed by real features. I'll revisit them when they are. | [#631](https://github.com/thejaustin/ShizukuPlus/issues/631), [#632](https://github.com/thejaustin/ShizukuPlus/issues/632) |
| Third-party plugin loading | Planned | | Needs a threat model first. | [#363](https://github.com/thejaustin/ShizukuPlus/issues/363) |
| Package name randomizing / stealth mode | Planned | | Being evaluated; the other fork this comes from calls it beta. | [#469](https://github.com/thejaustin/ShizukuPlus/issues/469), [#339](https://github.com/thejaustin/ShizukuPlus/issues/339) |

## Look and feel

| Feature | Level | What works | What doesn't / gaps | Links |
|---|---|---|---|---|
| Material 3 Expressive UI, floating nav bar, AMOLED+ | Works with known gaps | Four nav styles, drag to reorder, true black mode. | Capsule nav bar labels can get cut off. Only black, white and AMOLED+ themes. | [#700](https://github.com/thejaustin/ShizukuPlus/issues/700), [#657](https://github.com/thejaustin/ShizukuPlus/issues/657) |
| Expressive toggles | Stable | Shipped in r3459 (motion, wavy progress, dialogs, dock style). | Some of the newer pieces sit under "Expressive controls preview" (experimental). | |
| Per-surface looks, greyscale off icons, compact cards, quick card moves, switch designs | Experimental (off by default) | Optional looks under Experimental features. | May change. | |
| What's New timeline, activity log, built-in help | Stable | | None known. | |
| Accessibility (TalkBack) | Works with known gaps | Swipe actions in the actions menu. | Wider gaps remain. | [#41](https://github.com/thejaustin/ShizukuPlus/issues/41), [#50](https://github.com/thejaustin/ShizukuPlus/issues/50) |
| Translations | Works with known gaps | Crowdin sync. | Some languages still carry machine-drafted strings that are flagged for review. | |

## Roadmap

This is a direction, not a promise. Features are postponed during the stable-focus period.

**In development**
- Small boot and reconnect fixes: re-applying "auto-disable USB debugging" after a reboot, ignoring a stale TCP port, and repairing `adb_wifi_enabled` when Wi-Fi comes back. (From my own audit; there is no issue for them yet.)
- The Dhizuku activation guard ([#688](https://github.com/thejaustin/ShizukuPlus/issues/688)) reaching a release.
- Verifying the Device Owner restart path and cold-boot start on a device.

**Planned**
- A known-issues page and a Samsung wireless-debugging checklist.
- Tests and static checks in the pull request workflow (see [compare.md](compare.md)).
- Per-app temporary permissions ([#699](https://github.com/thejaustin/ShizukuPlus/issues/699)).

**Postponed**
- New Plus APIs, module and plugin support, per-app firewall, more themes, and anything else that is a feature rather than a fix.

**Won't do**
- Per-app NPU priority, until Android has a setting for it. Showing NPU use on Android 17 looks possible and is only an idea so far ([#633](https://github.com/thejaustin/ShizukuPlus/issues/633)).
- AdAway integration (removed).

## Things I could not verify

Marked "unverified" above: Android TV behavior, App Profiles, the Local ADB proxy, automation-app compatibility, and Watchdog behavior on every OEM. The Device Owner restart path and cold-boot start are known not to be device-verified yet.
