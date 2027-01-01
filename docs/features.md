# Everything Shizuku+ adds

The full list, with where to find each thing. The [README](../README.md) has the short version. Each part starts with what it means for you, then gets into the details.

A feature being on this page doesn't mean it's finished. [Feature status](feature-status.md) says how well each one works and what's still broken, and [How Shizuku+ compares](compare.md) sets it next to other managers and forks.

[When something goes wrong](#when-something-goes-wrong) · [Managing apps](#managing-apps) · [Root, Dhizuku and theming](#root-dhizuku-and-theming) · [Look and feel](#look-and-feel) · [Plus APIs](#plus-apis) · [Making existing apps work better](#making-existing-apps-work-better) · [Turning things off](#turning-things-off)

## When something goes wrong

**In short:** the service can stop, usually because the phone is trying to save battery. The Service Doctor works out why, and the Watchdog starts it again.

*   **Service Doctor**: Finds out why the service won't start or keeps stopping (wireless debugging and port discovery, battery optimization, Samsung Auto Blocker and Maximum Restrictions, Xiaomi/HyperOS, ColorOS/OxygenOS and TCL autostart, the background command limit and more) and offers a fix. During first-run setup you pick how much it does on its own: **Off** (security warnings only), **Quiet** (tells you, never acts), **Balanced** (tips and safe auto-fixes) or **Active** (also notifies for every problem). You can change it later in Settings → Startup & behavior → Service Doctor assistance.
*   **Watchdog**: Restarts the service when it stops unexpectedly, including when an OEM "sleeping apps" feature freezes the whole app. New installs turn it on the first time the service starts; an update keeps whatever you had before.
*   **Helper notifications**: Problems show up in one place. With the Watchdog on, its notification says whether Shizuku+ is running and offers a fix button when something's wrong; without it, one quiet notification updates in place. You pick how much you hear (off, only when it stops or needs you, or every problem), and nothing pops up over the app you're using.
*   **Quick Settings tile**: Check and toggle the service from your notification panel.

## Managing apps

**In short:** you decide which apps get access and how much of it. A scope is one kind of access. Turn off "package manager" for an app, for example, and it can't install or remove apps through Shizuku+.

*   **Per-app API scopes**: Limit what each authorized app can do (shell, package manager, activity manager, app ops, system settings). Turning off any scope also blocks shell commands, the interactive shell and the app's own background services for that app, and the choices are kept when Shizuku+ restarts.
*   **Safe by default for other apps**: Shizuku+'s riskier APIs for other apps (other apps' private data, SMS, contacts, location, screenshots, input, reboot) stay off until you turn them on in **Developer options → Unrestricted access** (unlock Developer options by tapping the version 7 times in Settings → About).
*   **Quick safety check** (optional, off by default): When an app asks for access, see where it was installed from, when, and its signing certificate. Add your own VirusTotal or Pithus key to also see whether scanners flag that exact APK; only its hash is looked up. Its settings are in **Modules & Plugins → Virus scanning**.
*   **Bulk management**: Select several apps to grant, revoke or hide them at once.
*   **Sorting**: A sort chip leads the filter row: name, last installed, last updated or granted first, and tap again to reverse.
*   **Swipe actions**: Pick what swiping left, swiping right and the long-press menu do in the app list. They're also in the TalkBack actions menu.
*   **App Profiles**: Per-app rules (Default, Block, Allow) that are applied as you switch between apps.
*   **App backup & restore**: Back up and restore apps, including split APKs and their data, to a folder you choose, and freeze or unfreeze them.

## Root, Dhizuku and theming

**In short:** these are for apps that expect more than Shizuku, without rooting your phone. Device Owner is the role a company's IT department has on a work phone. It can do a lot, and Android adds limits while it's on, so read the warning before you turn on Dhizuku Mode.

*   **Dhizuku Mode**: Shizuku+ can act as the Device Owner and share that with Dhizuku apps (Hail, OwnDroid and others), without root. "Activate now" sets it up through the running service, so no computer is needed. While it's active, Android blocks new Secure Folder, work profiles and similar, and the setup tells you that first. An experimental limited mode uses Profile Owner instead, for when Secure Folder or another profile is already there. Its settings and the device-owner tools are in **Modules & Plugins → Dhizuku** (Root integration links there too).
*   **Root Compatibility Hub & SU Bridge**: Lets apps that expect root run common `su` commands through Shizuku+ instead (details under [Making existing apps work better](#making-existing-apps-work-better)). Magic Setup points installed root apps at the SU Bridge in one tap.
*   **Theming on One UI 8+**: The System theming bridge lets Hex Installer and Substratum apply overlays without root on Android 16/17 and One UI 8+. It's still being built, so it's off by default in Settings → Experimental features.

> **Before you turn on Dhizuku Mode:** back up anything in Secure Folder or a work profile. Activation has wiped an existing Secure Folder ([#688](https://github.com/thejaustin/ShizukuPlus/issues/688)). Newer builds refuse to activate when they find another user or profile; [Feature status](feature-status.md#root-dhizuku-and-the-su-bridge) says where that stands.

## Look and feel

**In short:** make it look how you like. Most of this is optional, and anything marked experimental starts switched off.

*   **What's New timeline**: After an update, What's New shows the releases between the version you had and the one you have now on one timeline, with a "You were here" marker where you left off and the stretch you skipped highlighted along the rail.
*   **Floating navigation bar**: 2 to 5 tabs from Home, Apps, Hub, Service Doctor, Terminal and Settings, reordered by dragging, with Floating, Docked, Compact and Capsule styles and a few presets.
*   **AMOLED+**: A true black dark mode.
*   **Per-surface looks (experimental)**: Settings → Experimental features → Look & motion lets the Home status buttons and the navigation bar each follow your theme or be Material, AMOLED or Glass, with their own corner rounding.
*   **Show unavailable settings**: Settings that only matter when a parent switch is on are hidden by default; Developer options can grey them out instead so you can see everything that exists.
*   **New icon set (experimental)**: Turn on Experimental → Look & motion → New icon set to try Material Symbols Rounded icons on settings rows and the navigation bar, where the selected tab uses the filled version. The classic icons stay the default for now.
*   **One UI style**: Matches One UI 9's type sizes, weights and corners, for a Samsung phone that looks like the rest of its settings.
*   **Expressive morphing icons**: Setting icons morph from an "off" shape into your chosen shape when you switch them on, with Spin, Morph, Pop, Sweep or Liquid motion. There are Material's shapes plus the original hand-built "classic" ones, and experimental switch designs where the icon itself is the switch.
*   **Built-in help**: Offline guides with copyable commands and buttons that take you to the right place. Long-press any setting to see what it does and jump to its guide.
*   **Activity log**: A timeline of what the service and apps did, with search, filters, date groups, repeated events grouped together, and export.

## Plus APIs

**In short:** extra things other apps can ask Shizuku+ to do. You only notice them when an app you use supports them.

Shizuku+ offers extra system interfaces to other apps. None of these exist in stock Shizuku. The ones marked *experimental* are still being built: they're off by default and live in Settings → Experimental features.

*   **AICore+ Automation Bridge** (*experimental*): Privileged UI automation (hierarchy dumps, tap/swipe) for AI-driven tools — no root needed. ([added](https://github.com/thejaustin/ShizukuPlus/commit/e9bd1187))
*   **VM Manager** (*experimental*): Create, start and stop AVF virtual machines, on devices whose firmware supports AVF. Not working yet. ([added](https://github.com/thejaustin/ShizukuPlus/commit/c8e962f6))
*   **Privileged Storage Proxy**: Fast access to shared storage and read-only access to installed APKs for backup and file tools. Other apps' private data (`/data/data/`, `/Android/data/`, `/Android/obb/`) is off by default; turn on **Developer options → Unrestricted app data access** for tools like Neo Backup. `/data/data/` also needs root. ([added](https://github.com/thejaustin/ShizukuPlus/commit/c8e962f6))
*   **Device Spoofing** (*Spoof Device Identity*, *experimental*): Present a different device identity to get past device-specific restrictions. ([added](https://github.com/thejaustin/ShizukuPlus/commit/11867f44))
*   **Intelligence Bridge** (*AI Core Plus*, *experimental*): Screen context for AI tools (pixel colors, layer captures, system context). Its settings are in **Modules & Plugins → AI Core**, which shows once Developer options are unlocked or if you already had AI Core on. NPU scheduling isn't offered: Android decides NPU priority from which app you're using, and has no setting for a single app, so the call says "not supported" instead of pretending ([#633](https://github.com/thejaustin/ShizukuPlus/issues/633)). ([added](https://github.com/thejaustin/ShizukuPlus/commit/e9bd1187))
*   **Window tuner** (*Window Manager Plus*, *experimental*): Force free-form resizing, manage the Bubble Bar, and keep overlays alive. ([added](https://github.com/thejaustin/ShizukuPlus/commit/e9bd1187))
*   **System Theming Bridge** (*Overlay Manager Plus*, *experimental*): Privileged overlay management for rootless theming (e.g. Hex Installer). ([added](https://github.com/thejaustin/ShizukuPlus/commit/55f6b7c7))
*   **Network & DNS Governor**: Set Private DNS and limit an app's background data on metered networks. It isn't a firewall. ([added](https://github.com/thejaustin/ShizukuPlus/commit/55f6b7c7))
*   **Deep Process Control** (*Activity Manager Plus*): Lets process managers kill apps and set standby buckets more aggressively. ([added](https://github.com/thejaustin/ShizukuPlus/commit/55f6b7c7))
*   **Continuity Bridge** (*experimental*): State and task handoff between Shizuku+ devices. Not working yet. ([added](https://github.com/thejaustin/ShizukuPlus/commit/20cf14f7))

Building an app? The [Shizuku+-API](https://github.com/thejaustin/ShizukuPlus-API) repository has the documentation and client bindings.

## Making existing apps work better

**In short:** apps made for stock Shizuku, and some made for root, can run faster or work at all without their developers changing anything. The SU Bridge works like a translator: an app asks for something in root's language, and Shizuku+ does the closest thing it's allowed to do. When something really needs root, the app may be told it worked when it didn't, so don't count on it for flashing or kernel modules.

*   **Transparent Shell Interceptor**: Routes common `pm`, `am`, and `settings` commands through faster native APIs.
*   **Local ADB Proxy**: Emulates an ADB server on port 15555, so legacy apps can use Shizuku without Wireless ADB staying on.
*   **SU Bridge**: A Shizuku-backed `su` for non-rooted apps that support a custom root path. Common root commands are translated into real framework operations where shell UID allows it — `iptables --uid-owner` per-app blocks become live `NetworkPolicy` restrictions, `resetprop` reads/writes real system properties, and `chmod`/`chown` apply for real — falling back to mocked success only when an operation genuinely requires root (e.g. flashing partitions or loading kernel modules).
*   **`plus` CLI Helper**: A privileged command-line utility, available inside `rish`.
*   **Dynamic App Database**: Keeps app descriptions and suggestions in the UI up-to-date from GitHub.

## Turning things off

**In short:** everything Shizuku+ adds can be switched off.

*   **Modules & Plugins** (*experimental*, turn it on in Settings → Experimental features): one place for the optional plugins (for now the signed Sentry crash-reporting plugin, which is kept outside the app) and the built-in modules (AI Core, Dhizuku and Virus scanning). You choose whether it shows in Settings, the navigation bar or on Home. The module screens also open from their old places in Settings, even with the hub off.
*   **Settings → Advanced & diagnostics → Plus APIs**: the shell interceptor and the Plus APIs that are ready (storage, network, process control)
*   **Settings → Experimental features**: the Plus APIs and features still being built, plus optional look-and-feel choices (Look & motion, greyscale icons, compact cards), all off by default
*   **Home**: hide or rearrange cards in edit mode
*   **Settings → Advanced & diagnostics → Activity log**: turn logging off
