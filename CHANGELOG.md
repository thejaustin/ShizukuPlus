# Changelog

All notable changes to ShizukuPlus are documented here. See [AI_ATTRIBUTIONS.md](AI_ATTRIBUTIONS.md) for full AI pair-programming provenance and commit mapping.

## [Unreleased]

### ✨ Features
- **Shorter What's New** — The three biggest changes, an icon for each kind of change, and older releases by month. <!--try: changelog_style-->
- **Dhizuku apps that run their own code (experimental)** — apps built on newer Dhizuku versions can use their user services and commands with Shizuku+ as Device Owner. That gives them everything Shizuku+ can do, so it stays off until you pick the app under Dhizuku Mode → "Apps that may run code" and confirm. Removing an app there stops its code. <!--app: **More Dhizuku apps work** — Apps that need to run their own code can, once you allow each one in Dhizuku Mode. -->
- **One start card (experimental)** — Swap Home's separate start cards for a single one that suggests the best way to start on your device. Pin a method under Settings → Behavior. <!--try: combined_start_card-->
- **Try it from What's New** — Tap "Try it" under a change to open its setting.
- **Edit the bar in place** — Drag tabs to reorder or remove them, and tap one above the bar to add it. Undo is always there. <!--try: floating_nav_tabs-->
- **More apps recognised** — The built-in app list now describes about 1,050 apps, 135 more than before.
- **Undo on Home** — Resetting, hiding or showing a Home card can be undone.
- **Pages follow the bar** — Switching tabs slides the page in from the side its tab is on, even after you move Home. The bar stays still.

- **Moving settings previews** — the motion and progress previews keep playing in a shared frame with a Pause button; changing the selected style updates the comparison.
- **Script modules (experimental)** — Modules & Plugins can install script modules made for Shevery, Nightzuku or Shizuku-Next from a .zip, run their action and show its output live. You can read every script before installing, updates show what changed, and nothing runs until you tap Run. Background services and web pages inside modules aren't supported yet ([#675](https://github.com/thejaustin/ShizukuPlus/issues/675)). <!--try: experimental_modules_plugins_enabled-->
- **Easier add-ons** — Modules & Plugins can install an add-on from a file, so it works offline too. If something goes wrong it now says what (no connection, nothing published for your version, not signed by Shizuku+) and lets you pick a file instead. Built-in modules show whether they're on.
- **Modules & Plugins (experimental)** — Settings → Experimental → "Modules & Plugins" adds one screen for optional plugins and built-in modules, which you can show in Settings, the navigation bar or on Home. AI Core, Dhizuku and Virus scanning are built-in modules now; their old places in Settings link to them. AI Core still only shows once Developer options are unlocked. <!--try: experimental_modules_plugins_enabled-->
- **Catches a sneaky USB setting** — If your default USB mode stops Shizuku+ at every lock, Home tells you once and Service Doctor can fix it.
- **Missing Fix buttons** — Service Doctor now shows a button for failed starts, a broken ADB key, extra copies, automatic restart and Android's background limit.
- **Straight answers** — Descriptions and Service Doctor tips now say what really happens. DNS Governor isn't a firewall, faked firewall rules block nothing, and hidden apps are still visible to banking apps. Tips that didn't apply to your phone are gone.
- **Wireless debugging auto-off** — Its own switch now, separate from USB. It waits until Shizuku+ is up, so a failed start never locks you out. ([#761](https://github.com/thejaustin/ShizukuPlus/issues/761))
- **Free-form, per app** — Let a single app resize or open in a window. The app sheet also shows which Plus features it could use. ([#631](https://github.com/thejaustin/ShizukuPlus/issues/631), [#635](https://github.com/thejaustin/ShizukuPlus/issues/635))
- **Icon colours by meaning (experimental)** — Icons in Settings and on Home get a colour for what they're about, like green for status and blue for running the service. Off by default. <!--try: icon_color_meaning-->
- **Rearrange Settings (experimental)** — Drag, rename, re-icon or move any settings row, or build your own section. Search still finds everything.
- **Hide settings rows (experimental)** — Never touch a setting? Hide it while editing the layout, and bring it back whenever.
- **Stop button up top (experimental)** — Put an X in Home's top corner to stop the service. Moving a card now gives you an Undo too.
- **Mix and match looks (experimental)** — Give the status buttons and nav bar their own style: theme, Material, AMOLED or Glass. Each has its own corners too, from sharp to pill.
- **Less greyed-out clutter** — Settings you can't use yet stay hidden. Developer options can bring them back.
- **Crash notices that help** — If Battery Saver or battery optimization probably killed Shizuku+, the notice says so.
- **Auto-restart after updates** — Shizuku+ can restart itself after updating. Off by default, since connected apps drop for a few seconds.
- **Pick your Service Doctor** — Setup lets you choose Off, Quiet, Balanced or Active. The feature tour got a plain-English rewrite too.
- **Battery Saver heads-up** — One tip if Battery Saver could slow down restarts. Dismiss it for good if you don't care.
- **One dial for Service Doctor** — Off, Quiet, Balanced or Active. Set how much it does on its own in one place.
- **Dhizuku with Secure Folder (experimental)** — Secure Folder blocking Device Owner? Limited mode works alongside it and leaves your profiles alone.
- **Greyscale off icons (experimental)** — Icons lose their color when a setting is off, and it flows back in when you flip it on.
- **Compact Home (experimental)** — Smaller text and tighter spacing, so more fits on Home.
- **Quick card moves (experimental)** — Hold a card, drag it, let go. Done.
- **Wallet & RCS repair** — Service Doctor checks what can trip up Google Wallet and Messages. You pick which fixes run.
- **New Expressive controls (experimental)** — Try wavy progress bars, shape-shifting loaders and split buttons early.
- **Private `plus log`** — Choose what the command can show: nothing, just the terminal app's activity, or everything.
- **Add-ons from Home** — Long-press the Compat Hub button to install Compat Hub or Dhizuku Compat. ([#670](https://github.com/thejaustin/ShizukuPlus/issues/670))
- **TalkBack swipe actions** — Everything you can swipe in the app list is in the TalkBack menu too. ([#41](https://github.com/thejaustin/ShizukuPlus/issues/41))
- **Dhizuku Compat add-on** — A tiny APK that gets apps with an older Dhizuku library, like Amarok, talking to Shizuku+.
- **Dhizuku Mode, no PC** — Tap "Activate now" and you're set. On Android 12+ you can keep your accounts signed in. ([#674](https://github.com/thejaustin/ShizukuPlus/issues/674))
- **Background update checks** — Check every 6 hours, 12 hours or daily, with one notification per new version. Off by default. ([#673](https://github.com/thejaustin/ShizukuPlus/issues/673))
- **Fresh libraries** — Everything under the hood is on its latest stable version, including a security fix in Guava.
- **Pick your repairs** — Check the fixes you want. Service Doctor remembers, even in the background. ([#656](https://github.com/thejaustin/ShizukuPlus/issues/656))
- **Fixes for failed starts** — Port search timing out or pairing stuck? Service Doctor offers TCP mode or a fresh ADB key. ([#656](https://github.com/thejaustin/ShizukuPlus/issues/656))
- **Know who's asking** — Access requests show where the app came from, when you installed it and its signature. VirusTotal and Pithus are optional.
- **Make the nav bar yours** — Drag tabs into any order and pick Floating, Docked, Compact or Capsule.
- **No duplicate Settings button** — Settings in your nav bar? The one in the top bar goes away.
- **Per-app limits** — Decide what each app can use: shell, package manager, app ops, system settings and more. ([#645](https://github.com/thejaustin/ShizukuPlus/issues/645))
- **Bulk app actions** — Allow, revoke or hide a bunch of apps at once. ([#1](https://github.com/thejaustin/ShizukuPlus/issues/1))
- **One notification for problems** — Issues and their fixes update in place, so your shade doesn't fill up.
- **Lock your Home layout** — No more moving cards by accident. ([#590](https://github.com/thejaustin/ShizukuPlus/issues/590))
- **One-tap sorting** — Sort apps by name, install date, update date or access, right from the filter row.
- **Trusted Wi-Fi picker** — Pick saved networks from a list. No typing, no location permission.
- **Restores ask first** — Found an old backup? You decide if it's applied, and sensitive settings need an extra OK.
- **Unlock every setting** — A developer option that keeps every setting tappable, even if something it needs is off.
- **Smoother card dragging** — Grab a card anywhere while editing. Drops land where you expect, and the edges scroll for you.

### 🔒 Security & Privacy
- **Pauses end with the app's access** — if you deny an app or reset its access, other apps it had paused through Shizuku+ are resumed right away.
- **Safer add-on installs and restores** — the Compat Hub, add-ons and restored apps no longer pass through a shared folder where another shell app could swap the file.
- **Dhizuku calls stay outside Shizuku+** — an app allowed to use Dhizuku can't relay calls to Shizuku+'s own internal services.
- **Releases you can check** — every release now has a VirusTotal scan in its notes and a signed record of the build it came from.
- **No crash-reporting SDK in the app** — Crash reporting moved into a separate, signed Sentry plugin you download from Modules & Plugins. Without it, the app sends no crash reports. Session tracking in the plugin is off by default.
- **Personal data, per app** — Block one app from SMS, contacts, location, screenshots and input through Shizuku+, and leave the rest alone.
- **Location permission, gone** — It was left over from an old Wi-Fi picker. Nothing used it, so it's out. ([#755](https://github.com/thejaustin/ShizukuPlus/issues/755))
- **Apps can't share their access** — An allowed app could give Shizuku access to other apps without asking you. Not anymore. ([#739](https://github.com/thejaustin/ShizukuPlus/pull/739), thanks @djbclark)
- **Installs start with zero permissions** — Apps installed through Shizuku+ used to get every permission they asked for. Now you decide. ([#740](https://github.com/thejaustin/ShizukuPlus/pull/740), thanks @djbclark)
- **Screen access needs your OK** — AI Core+ screenshots, on-screen text, taps and typing now need "Personal data & device control" on. ([#742](https://github.com/thejaustin/ShizukuPlus/pull/742), thanks @djbclark)
- **Elevation follows your limits** — Elevating an app skips anything you've turned off for it. ([#744](https://github.com/thejaustin/ShizukuPlus/pull/744), thanks @djbclark)
- **Safer app restores** — Backups get checked before unpacking, so a bad archive can't write outside its folder. ([#741](https://github.com/thejaustin/ShizukuPlus/pull/741), thanks @djbclark)
- **Revoking works right away** — Turn something off and connected apps lose it on their very next call. ([#743](https://github.com/thejaustin/ShizukuPlus/pull/743), thanks @djbclark)
- **Safer silent updates** — The checked file goes straight to the installer, so no other app can swap it. ([#745](https://github.com/thejaustin/ShizukuPlus/pull/745), thanks @djbclark)
- **Device Owner, explained first** — See exactly what it blocks (Secure Folder, work profiles and more) before you activate it.
- **Your Secure Folder is safe** — Activation stops if you have Secure Folder or any other profile, since going ahead could wipe it. ([#688](https://github.com/thejaustin/ShizukuPlus/issues/688))
- **System apps are off limits** — You can't freeze or remove apps your phone needs to work, like System UI or Settings.
- **Terminal setup skips su** — Only rish gets exported unless you ask for su, which Wallet and banking apps can flag.
- **Unfinished APIs start off** — APIs still being built moved to Experimental. Had one on? You'll be asked once if you want to keep it.
- **Starter runs its own app** — Starting from a computer always runs the APK it came with, so nothing can pose as it.
- **Permission locked to Shizuku+** — Only a permission from an app signed like yours counts. Stock Shizuku's still works.
- **Cleaner logs** — Your hidden apps, per-app limits and custom su path stay out of the system log.
- **No fake Dhizuku prompts** — Only connected apps can ask for access. Using Dhizuku Compat? Update it together with Shizuku+.
- **Risky APIs start off** — Personal data and device control only work for other apps once you turn them on.
- **Open port? You'll know** — Wireless ADB left open on untrusted Wi-Fi always warns you, even with notifications turned down.
- **Local ADB checks keys** — Every new connection has to prove its key, and gets its own prompt.
- **Limits that hold up** — Quoting tricks, chained commands and background helpers can't get around your per-app limits. ([#648](https://github.com/thejaustin/ShizukuPlus/issues/648))
- **Private crash reports** — Your other apps, addresses and network names get stripped before a report goes anywhere.
- **Backups keep your secrets** — API keys, hidden apps and your ADB key stay out of cloud and unencrypted backups.
- **Private copy** — Logs, script output and crash reports don't show up in clipboard previews.
- **One trusted manager** — The service only listens to a manager signed like the one that started it.
- **No fake updates** — Prompts only install files Shizuku+ downloaded, and check them again right before.
- **Limits survive restarts** — Your per-app limits and firewall now apply before any app reconnects.
- **Limited apps lose shell** — Turn off any scope and that app can't run shell commands to get around it.
- **Keep shell for some apps** — Got an app that needs its shell? Flip "Keep shell commands" in its scopes. ([#746](https://github.com/thejaustin/ShizukuPlus/pull/746), thanks @djbclark)
- **Tighter Dhizuku relay** — Dhizuku apps can't use the relay to call Shizuku+ itself.
- **Private settings stay private** — Other apps can't read your hidden apps, per-app limits or custom su path.
- **No tap-jacking** — Permission prompts ignore taps through other apps' overlays on Android 11 and older.

### 🛠 Fixes & Improvements
- **Menus you can see** — Pop-up menus have round corners and an outline, so they no longer melt into a black background.
- **Glass right away** — Pick Glass for the navigation bar and it blurs at once, not only after you reopen the page.
- **Missing setting icons** — Status card buttons and a few others show their icon again.
- **Start no longer hangs with USB debugging off** — Shizuku+ switches it back on if you allow that, or tells you when Android won't let it. ([#791](https://github.com/thejaustin/ShizukuPlus/issues/791))
- **Whole navigation labels** — Letters like g and p are no longer cut off at the bottom of the navigation bar. ([#700](https://github.com/thejaustin/ShizukuPlus/issues/700))
- **Tighter Apps page** — The empty band above the title is gone. ([#787](https://github.com/thejaustin/ShizukuPlus/issues/787))
- **Stopped means stopped** — With Intelligent auto-reconnect on, opening the app no longer restarts a service you stopped yourself.
- **Search finds the switch** — Tap a setting that's hidden for now and you land on the one that brings it back.
- **Back with your Wi-Fi** — If the service stopped because Wi-Fi dropped, Watchdog starts it again once Wi-Fi is back.
- **Start after a reboot** — Shizuku+ no longer tries a leftover TCP port that nothing is listening on. It looks for the real one instead.
- **Sturdier service** — One app sending a broken or empty command can no longer stop the service for every other app.
- **Readable light theme** — Setting names and descriptions are dark on light again. ([#775](https://github.com/thejaustin/ShizukuPlus/pull/775), thanks @MusiCode1)
- **AI Core+ reconnects** — It comes back by itself after the service restarts. ([#774](https://github.com/thejaustin/ShizukuPlus/pull/774), thanks @MusiCode1)
- **Chinese and Hebrew** — Many more texts are translated. ([#736](https://github.com/thejaustin/ShizukuPlus/pull/736), [#737](https://github.com/thejaustin/ShizukuPlus/pull/737), [#763](https://github.com/thejaustin/ShizukuPlus/pull/763), [#772](https://github.com/thejaustin/ShizukuPlus/pull/772), [#781](https://github.com/thejaustin/ShizukuPlus/pull/781), thanks @Yizutt, @mcytd-trumpet, @YW-noob and @MusiCode1)
- **Home icon colours** — Two-tone icons on Home cards use their proper colour again instead of plain white, and the tick in colour-matched switches is easy to see.
- **rish tells the truth** — A command that fails in rish now reports its real exit code instead of always 0, so scripts can react to it. Export rish again to get this.
- **Closed terminals clean up** — Closing the terminal ends the rish command it was running. Use `nohup` for one that should keep going.
- **Background commands no longer block a restart** — A command left running from rish could keep Shizuku+ from starting again.
- **Better with TalkBack** — Device Control, the Permission Manager and the icon studio now say what a control is and whether it is on, and the navigation bar no longer has an extra stop that does nothing. ([#41](https://github.com/thejaustin/ShizukuPlus/issues/41))
- **Big files get time** — Large installs, copies and deletes made through the Plus API are no longer cut off after a minute.
- **Device Owner handover** — Shizuku+ now accepts the Device Owner role from an app that can pass it on, such as Dhizuku. ([#718](https://github.com/thejaustin/ShizukuPlus/issues/718))
- **Plus features work on more phones** — many calls apps make through Shizuku+ failed or hit the wrong profile on some Android versions and work profiles; they now adapt to the version and the profile the app is in.
- **ADB proxy reports results properly** — computer-style adb clients get exit codes, and input goes to the right command when several run at once. ([#776](https://github.com/thejaustin/ShizukuPlus/pull/776), thanks @MusiCode1)
- **Fewer crashes at launch** — Shizuku+ no longer crashes on some phones when it opens, or when the ADB dialog closes early.
- **Floating navigation bar no longer fills the screen** — the animated active pill no longer stretches its wrap-content container to full height. Long tab labels such as Service Doctor also fit against the narrowest tab slot.
- **Navigation bar labels and tab switching** — Longer tab names such as Service Doctor now shrink slightly to fit instead of being cut off ([#700](https://github.com/thejaustin/ShizukuPlus/issues/700)), and the label row no longer moves when you change tab. The highlight now stretches from one tab to the next as the screen slides across, the tapped icon bounces, and with animations off the next tab just appears.
- **Fewer crashes on older phones** — on some Android 8.1 and 9 phones, Shizuku+ no longer crashes when an app starts its background service.
- **Clearer compatibility helper install errors** — if the phone's installer rejects the helper with its own error code, or another Shizuku fork already uses its name, the message says so.
- **Smoother wireless debugging pairing** — reading the pairing code from Settings no longer freezes Shizuku+ when the Settings app is slow to answer.
- **Fewer crashes in settings and automation** — opening the changelog and then leaving the screen, turning on automation with no rules set, and "allow all" while another Shizuku app owns the service no longer crash or log errors for every app.
- **No more blank Settings** — Coming back to Settings after Android closed the app in the background shows your page again, not an empty screen.
- **Links find their setting** — Opening a setting from search or a link now scrolls to it and highlights it, even inside a folded group.
- **Settings stay on the page you were on** — changing a look in Experimental (such as the icon set) no longer throws you back to the top of Settings, and the Plugins pages keep their scroll position when you change something.
- **Start on boot only controls the start** — Turning it off no longer also stops the Watchdog, automations, USB-debugging auto-disable and SU Bridge setup after a reboot. Your current choice is kept.
- **Device hardening shows its parts** — Four switches now. The two that affect other apps start off on new installs; updates keep your choice. <!--try: device_hardening_enabled-->
- **Clearer root-compatibility settings** — With Shell accelerator off, the SU Bridge and root-mocking settings are greyed out and say so, with a link to the switch.
- **Simpler crash reporting page** — Tools for developers only show once Developer options are on.
- **One crash-reporting switch** — The crash reporting row in Advanced now opens the Sentry plugin screen instead of being a second switch.
- **Theme apps can apply and undo resource overlays** — with Shizuku+ running as root on Android 12+, apps using the Plus API can now turn their colour and size overlays on, off and remove them. Before, Shizuku+ reported success but the overlay stayed off and couldn't be removed. Each app can only change its own.
- **Updates no longer add Shizuku+ to cloned or work profiles** — the built-in updater and the Compat Hub and add-on installers now install only for the profile you're using. If a second copy already exists in another profile, it can no longer reset your settings after an update ([#777](https://github.com/thejaustin/ShizukuPlus/issues/777)). <!--app: **Updates stay in your profile** — Updating no longer adds a second copy to cloned or work profiles, and such a copy can't reset your settings. -->
- **Apps in cloned profiles and Secure Folder can ask for access** — their requests now show in your main profile, as work profile apps' already did. Before, they were refused without asking unless Shizuku+ was installed there too ([#777](https://github.com/thejaustin/ShizukuPlus/issues/777)).
- **Extra copies say what they are** — Shizuku+ in a second profile now shows the service settings that really apply, locked, and no longer runs its own Watchdog, start on boot or update checks. Service Doctor finds extra copies and can remove them after asking.
- **Switches tell the truth** — A few showed off while they were on. Fixed.
- **Fewer slowdowns** — Fixed a memory leak and a pairing freeze. Failed Compat Hub installs also say which app is in the way.
- **Your debugging switches win** — Choose if starting can turn on USB debugging, and if turning off Wireless debugging pauses auto-restart.
- **Bigger AI Core+ dumps** — Huge pages come through whole, with positions so tools can tap what they read. ([#759](https://github.com/thejaustin/ShizukuPlus/pull/759), thanks @annadostoevskaya)
- **Never misses an update** — Shizuku+ keeps watching until an update really finishes.
- **No Wi-Fi, no hang** — Starting without Wi-Fi falls back to the local connection right on time.
- **Sturdier pairing** — Android 12+ now pairs through an official API, so future updates are less likely to break it.
- **No more jumpy cards** — The card you're holding stays under your finger.
- **Full scope names** — Nothing gets cut off in the API Scopes dialog.
- **Asks for network access** — On Android 16 and 17, a background start that needs local network access asks once and explains why. ([#727](https://github.com/thejaustin/ShizukuPlus/issues/727))
- **Neo Backup works again** — We had the wrong package name. Its settings apply now. ([#345](https://github.com/thejaustin/ShizukuPlus/issues/345))
- **NPatch apps work** — Patched apps that only list the original Shizuku are accepted now. ([#606](https://github.com/thejaustin/ShizukuPlus/issues/606))
- **Tall fonts fit** — Nav labels don't get chopped with handwritten or theme fonts. ([#700](https://github.com/thejaustin/ShizukuPlus/issues/700))
- **Restart button works** — It really stops the old service and starts the new one now. ([#729](https://github.com/thejaustin/ShizukuPlus/issues/729))
- **No needless restarts** — After an update, Shizuku+ restarts by itself only if the running service is really the old one. ([#729](https://github.com/thejaustin/ShizukuPlus/issues/729))
- **Android 17 work profiles** — Apps in a work profile or second user reconnect after a restart again.
- **No old grants sneaking in** — Only access Shizuku+ recognizes carries over when the service starts.
- **Wireless ADB survives reboots** — It comes back when Wi-Fi does, and a leftover TCP setting can't confuse it. ([#667](https://github.com/thejaustin/ShizukuPlus/issues/667))
- **USB auto-off after reboots** — The setting kicks back in once your phone has started.
- **TCP mode tells you** — If it needs the one-time `adb tcpip` step, it says so.
- **Tap to read more** — Long notes open up now. They used to just cut off.
- **"Custom" makes sense now** — It only shows up when you've set the Service Doctor switches yourself.
- **Solid docked bar** — Content doesn't show through the docked nav bar anymore.
- **Help that's on topic** — Each Service Doctor row opens help for that exact check.
- **"Tap to…" works** — Tapping a problem on the status card opens its help.
- **Readable status card** — No more dark-on-dark buttons with custom accents or high contrast. ([#687](https://github.com/thejaustin/ShizukuPlus/issues/687))
- **Steadier card moves** — Cards make room at the halfway point and stop jumping back and forth.
- **Traceable crash reports** — Reports carry an ID, so the crash you send can be matched exactly.
- **App Backup fits big text** — Buttons moved to their own line, so app names stay readable. ([#684](https://github.com/thejaustin/ShizukuPlus/issues/684))
- **See who uses Dhizuku** — The row shows how many apps are allowed, and tapping it lets you revoke them. ([#683](https://github.com/thejaustin/ShizukuPlus/issues/683))
- **Fewer false alarms** — Small hiccups that fix themselves don't count as errors.
- **Dhizuku without Shizuku** — Hail, MDPC and friends keep working even when the service is off. ([#680](https://github.com/thejaustin/ShizukuPlus/issues/680))
- **Fewer freezes** — Sending a crash report doesn't lock up the app.
- **Smoother app list** — Icons don't get stuck faded after a fast scroll.
- **Less dead space** — Lists leave just enough room for the floating nav bar.
- **Clear update blocks** — If Dhizuku Mode is stopping an update, you're told what to do.
- **Fewer app crashes** — Apps on the Shizuku+ API get "not available" instead of crashing on an older service.
- **Android 17 crash fixes** — Starting, stopping and wireless repairs hold up on Android 17.
- **No surprise restarts** — Opening the app on Wi-Fi leaves a running service alone.
- **Fewer crashes** — Fixes in Service Doctor, Permission Manager, rish, What's New and more.
- **Watchdog waits for unlock** — It starts once you unlock, so it doesn't fail while the phone's still locked.
- **Not our service? You'll know** — Home tells you when another app or an older build started Shizuku.
- **Quieter reports** — Normal stuff, like cancelling an install, isn't logged as an error.
- **Hands off your debugging** — Background repairs leave Wireless debugging and your Wallet data alone. ([#656](https://github.com/thejaustin/ShizukuPlus/issues/656), [#677](https://github.com/thejaustin/ShizukuPlus/issues/677))
- **Clean stops** — Stopping doesn't flick ADB on for a second anymore.
- **Honest stealth labels** — Hiding and cloaking say what they really do. They don't hide root from banking apps.
- **User service crash fixed** — Apps like Duo Fold Live don't take the service down.
- **Tidier settings** — Activity log, updates and nav bar options each live in one place.
- **Translation fixes** — Cleared out old translations with the wrong command, plus some broken strings.
- **Real update errors** — Blocked update? You'll see which app is in the way and why.
- **Compat Hub is back** — The APK is on GitHub releases again.
- **Dhizuku policy apps work** — MDPC and OwnDroid forks can see and set policies again. ([#670](https://github.com/thejaustin/ShizukuPlus/issues/670))
- **Watchdog double-checks** — If the service doesn't come back, it tries once more and then tells you.
- **No more stuck searches** — The port search moves on after 10 seconds.
- **Root start on Motorola and more** — Shizuku+ asks Magisk first when a phone ships its own su. ([#669](https://github.com/thejaustin/ShizukuPlus/issues/669))
- **What's New shows up** — Updating doesn't throw you back into onboarding.
- **Add-ons got real icons** — Compat Hub and Dhizuku Compat are easy to tell apart now.
- **Grouped app list** — Split apps into Allowed and Not allowed. Bulk changes come with Undo.
- **Search within reach (experimental)** — Move search and filters to the bottom of the Apps screen, right by your thumb.
- **Dhizuku apps can ask** — Amarok, MDPC and others can request access right from the app. ([#670](https://github.com/thejaustin/ShizukuPlus/issues/670))
- **Updates work next to Dhizuku** — No more "App not installed" when you have the Dhizuku app.
- **Unplug and keep going** — Shizuku+ stays running after you pull the USB cable.
- **USB debugging stays off** — Turn it off and Shizuku+ won't turn it back on. ([#656](https://github.com/thejaustin/ShizukuPlus/issues/656))
- **Steadier on Android 15** — Settings crashes fixed, and background starts work better. ([#646](https://github.com/thejaustin/ShizukuPlus/issues/646))
- **One service at a time** — Watchdog can't start a second copy by accident.
- **Self-cleaning updates** — Old update files get deleted once they're installed.
- **Tidier Activity Log** — Repeats from the same app stack up with a count. ([#629](https://github.com/thejaustin/ShizukuPlus/issues/629))
- **Auto Blocker, detected** — Reads Samsung's real switch on One UI 6 to 8 and links you right to it.
- **Safer app backups** — If a restore fails halfway, the original app is kept.
- **`appops` reset works** — Setting an op to default really puts it back to default. ([#648](https://github.com/thejaustin/ShizukuPlus/issues/648))
- **Fewer false crash alerts** — Dropping off Wi-Fi isn't a crash, so it isn't treated like one. ([#625](https://github.com/thejaustin/ShizukuPlus/issues/625), [#626](https://github.com/thejaustin/ShizukuPlus/issues/626))
- **Tidy Downloads** — No more extra backup copies left in your Downloads folder. ([#651](https://github.com/thejaustin/ShizukuPlus/issues/651))

### 🎨 Look & Feel
- **Centred nav bar icons** — With labels set to "Selected only", the other tabs' icons now sit in the middle of the bar.
- **Cleaner filter chips** — The dark band cutting through chips at the edges is gone.
- **Colored icons stay colored** — in Modules & Plugins and Crash Reporting, icons no longer turn plain white after the page refreshes.
- **Tinted setting names (experimental)** — Give setting names a light touch of your accent color. Off by default. <!--try: tinted_setting_titles-->
- **Home scrolls smoothly again** — the big title and the cards move together. Before, the title could fade away and snap back while the cards stayed still.
- **Rounded PLUS label** — the PLUS label on the main Settings page has the same rounded shape as every other label.
- **Smoother release notes** — long lists are grouped by topic; opening one resizes and fades in together, and a "Next" button at its end takes you straight to the next topic.
- **New icon set to try** — Experimental → Look & motion → New icon set swaps settings rows and the navigation bar to Material Symbols Rounded icons, and the selected tab gets a filled icon. The classic icons stay the default while the new set is reviewed. <!--try: experimental_icon_set-->
- **One UI 9 look** — Text and corners match Samsung's latest.
- **Simpler Personalization** — One less row to scroll past.
- **11 palette styles** — Vibrant, Tonal, Expressive and more. New installs can pick Shizuku or phone colors at setup.
- **Fluid moves by default** — Home cards glide and icons spin into shape out of the box.
- **Titles-only editing** — Cards shrink to their titles while you arrange them, so they're easier to move.
- **Easier changelog** — Headlines first. Tap one for the details.
- **Classic shapes are back** — Cookie, clover, sunny, gem, flower and burst are back.
- **Switches that morph** — Material 3 Expressive switches everywhere, with a check in the thumb.
- **Livelier switches** — The thumb grows under your finger, and off icons look properly off.
- **Preview your outline** — The status outline options show their real colors before you pick.
- **Livelier timeline** — Dots spring into your icon shape, and the path to the latest release lights up.
- **Matching help sheets** — Help pages use the same text styles as the rest of the app.
- **Borders everywhere** — Card borders cover settings, apps, Service Doctor and System Hub.
- **True black** — Home and dialogs go fully black in AMOLED mode.
- **Smoother motion** — Better springs for cards, sheets and tabs.
- **Floating nav, fixed up** — Centered icons, better margins, and messages that sit right above the bar.

### 🛠️ For app developers
- **Pauses that end by themselves** — `suspendAppWithLease()` pauses an app for a limited time; it comes back when the time is up or your app lets go or is uninstalled, even if your app isn't running. <!--app: **For launchers and focus apps** — Apps they pause come back on their own, even if the launcher is removed. -->
- **Recents without polling** — register for task changes, remove several tasks at once and open a task in split screen.
- **Ask before you show it** — window and task features report what this phone really supports, so apps can hide the rest.
- **More device controls** — location, dark theme, Do Not Disturb, battery saver, extra dim, always-on display, lock and wake the screen, open or block the notification shade, and restart System UI.

## [v13.7.0-p1 — Major Stable Release] - 2026-10-25

### 🌟 Highlights

- **A real Expressive redesign** — Springy motion, morphing icon shapes, better type and corners that match on every screen.
- **Easier pairing** — Type the code right over Settings, watch it connect live, or let Shizuku+ fill it in.
- **You're in control** — Crash reports, automation apps and AICore+ all wait for your OK.
- **Faster and lighter** — Apps connect about 3x sooner after a start, and the service uses a lot less memory.
- **Three screens, rebuilt** — New Icon Studio, System Hub and Activity Log, plus an optional floating nav bar.

### 🔒 Privacy & Security
- **Crash reports are opt-in** — Nothing gets sent until you say yes, and personal info is stripped out.
- **Automation asks first** — Tasker and Locale need your OK to start or stop Shizuku+. Updating keeps your current setup.
- **AICore+ waits for you** — Its accessibility service only runs after you turn it on yourself.
- **Only the real manager** — Another app can't take over by using our package name.
- **Shizuku+ takes less** — It used to give itself 11 permissions on every start. Now it only allows what it uses.
- **Safer from day one** — New installs start with TCP mode and the root bridge off.
- **Safer restores** — A backup asks before turning on anything that gives apps access.

### 🐞 Crash reports
- **Pick your crashes** — Shizuku+ keeps the last 10, and you choose which ones to share. ([#628](https://github.com/thejaustin/ShizukuPlus/issues/628))

### 🔌 Pairing & Connection
- **Pairing pops up again** — Enter the code without pulling down your shade.
- **Live pairing status** — See searching, found, paired or what went wrong, then start right there.
- **Auto-fill the code** — An optional helper types the 6-digit pairing code for you.
- **rish works again** — Fixed the VerifyError in rish and the SU Bridge. No need to export it again. ([#626](https://github.com/thejaustin/ShizukuPlus/issues/626))
- **MT Manager works** — Apps with the older rish loader can connect again.

### ⚡ Performance
- **3x faster connections** — Apps get hooked up much sooner after a start.
- **Lighter service** — About 56 MB less memory on a test phone, for a download that's about 4.6 MB bigger.
- **Smooth System Hub** — Stats update in the background, so scrolling doesn't stutter.

### 🎨 Appearance
- **Corners that match** — Every screen follows your Shape Style and corner rounding.
- **Switches you can read** — A check for on, an X for off, on every switch.
- **Buttons that squish** — Buttons change shape when you press them, and choices sit together in groups.
- **New loading animation** — The Material 3 loader replaces the old spinner.
- **Confirmations in place** — They show up on the screen you're on instead of as toasts.
- **Readable snackbars** — They stand out from cards and match your shapes.
- **System Hub looks right** — Solid colors, your shapes and your accent.
- **App bars that shrink** — Titles collapse as you scroll, and long app names wrap.
- **Back previews** — Closing an app or a selection follows your finger.
- **Slide transitions (experimental)** — Screens slide forward and back.
- **See it before you pick it** — Accents and shapes are tiles that show the real thing.
- **One slider for corners** — From Sharp to Maximum, for the whole app.
- **Better bold text** — Headings get heavier, body text stays easy to read.
- **Springier motion** — Cards, buttons and icons move on springs you can interrupt.
- **New icon shapes** — Cookie, Clover, Sunny, Gem or Flower.
- **Better on AMOLED** — Controls stay visible on pure black, and the stray bars are gone.
- **Full color schemes (experimental)** — Your accent colors the whole app, backgrounds and all.
- **High contrast, fixed** — It applies right away and works in light mode.
- **Floating nav bar (experimental)** — Docked, Floating or Compact, with real frosted glass on Android 12+.

### ⚙️ Settings
- **Settings, reorganized** — Shorter headers, better groups and chips to jump around.
- **New controls** — Sliders you can feel, color tiles and grouped buttons.
- **A home for experiments** — Try unfinished stuff without opening Developer options.
- **A better About page** — App info, updates and project links, all sorted.
- **Status at a glance** — Settings shows if Shizuku+ is running and how it started.
- **Settings where you'd look** — Security checks, scripting, help and more moved somewhere that makes sense.
- **Clearer names** — Settings are called the same thing everywhere.
- **Better TalkBack** — Sliders read their step names, and buttons don't repeat themselves.
- **Settings bugs squashed** — Trusted networks stay visible, haptics show their real setting, switches buzz once, and search doesn't crash.

### 🧩 Icon Studio, System Hub & Activity Log
- **Icon Studio, rebuilt** — Preview on a real wallpaper, and Save PNG really saves.
- **Activity Log, rebuilt** — Timeline, search, filters, export and real app names.
- **Compat Hub progress** — See each step as it installs or uninstalls.

### 🏠 Home & Apps
- **No "0 apps" flash** — Home shows the right number from the start.
- **App info stays fresh** — Descriptions and tips refresh from GitHub daily.
- **Cleaner Home cards** — No hidden checked state, and the report link is a proper button.
- **Clearer Home labels** — Titles match, and the Wireless debugging card knows when you're already connected.
- **Fake badges, gone** — "Plus upgrade available" did nothing, so it's out.

### 📰 Changelog
- **Cleaner changelog** — Close fits, and empty releases are hidden.

### 🌐 Localization
- **Chinese is complete** — Simplified and Traditional are done and Azerbaijani is up to date. Thanks, translators!
- **Settings work in every language** — Some translations broke style and swipe choices. Fixed.
- **Logs in your language** — Activity log, live notification and self-test are translated.
- **20 more languages caught up** — Machine-assisted for now, and marked for native speakers to review.

### 🛠️ For app developers
- **Honest NPU call** — `IAICorePlus.scheduleNPULoad()` returns `success=false` with `reason="not_supported"` until it really works (#633).

---

## [v13.7.0 — Major Stable Release] - 2026-10-19

### 🌟 Highlights & What's New

- **App Icon & Name Camouflage** — Disguise Shizuku+ in your launcher as *Dev Tools*, *Files & Storage*, *Quick Notes*, or *Android System*—or pick between the modern Shizuku+ and Classic icon. It's fully integrated into Settings → Personalization.
- **Streamlined About Screen & All-in-One Update Card** — The About screen is cleaner than ever without cluttered section headers. Version, Changelog, and What's New tour lead the way, followed by the update controls: check for updates, the Stable / Dev channel, auto-check and auto-install.
- **Interactive Multi-Card Onboarding Tour** — Whether you're setting up for the first time or checking out recent updates, an 8-card interactive walkthrough introduces you to gestures, theming, Network Trust Shield, and layout controls. You can revisit it anytime via What's New or Settings → About.
- **Normalized Home Card Margins & Status Card Styling** — Eliminated launch animation glitches that made cards appear with uneven margins. The Server Status card now has proper breathing room at the top, along with optional outline borders matching the home cards.
- **Instant & Smarter Wireless ADB** — Connects to Wireless Debugging in a fraction of a second on boot and network changes. Shizuku+ probes candidate ports in parallel and never stacks duplicate "Allow USB debugging?" prompts.
- **Quiet & Respectful Notifications** — Background restarts, pairing prompts, and update downloads won't overwhelm your status bar with repetitive sounds, buzzes, or heads-up popups. Plus, there's a dedicated toggle to silence watchdog alerts entirely.
- **Rock-Solid Stability on Android 16 & 17** — Fixed Compose-backed preference crashes on Android 16 devices (like OnePlus PMB110) and prevented app bar layout crashes when changing system font or display sizes.
- **Persistent Permissions & Broad App Compatibility** — All permission grants are saved immediately so reboots and sudden restarts never wipe your preferences. Binder compatibility regressions have also been completely resolved for third-party utilities like Total Commander and Installer X Revived.

---

### 🛠️ Developer & Technical Changelog

### 🐛 Bug Fixes

#### Server / Binder
- **Fixed permission changes lost when the server is stopped or restarted soon after** — the server wrote `shizuku.json` 10 s after a change, and `exit()` called `System.exit(0)` without writing a change still waiting, so a grant, revoke or removal followed within 10 s by Stop, a restart from the app (the starter kills the running server) or a crash was gone at the next start. A change the user makes is now written at once on the worker thread; start-up's bulk reconcile still writes once after 10 s. `exit()`, the uncaught-exception handler and the manager-uninstalled exit write any change still waiting first, waiting at most 2 s for it, and the config is serialized under the manager's lock so the worker's write and an exit's write reach the disk in order.
- **Fixed a permission change being lost when saving the config fails** — a failed write of `shizuku.json` (a full disk, say) was logged and dropped: nothing tried it again, and the change lived only in memory until the next restart lost it. `AtomicFile.finishWrite` also only logs a failed sync, close or rename, so some failed saves were not even noticed. The server now syncs the data itself, checks after `finishWrite` that the file holds as many bytes as were written, and on a failure keeps the change waiting and tries again after 1, 2, 4 and 8 s, then every 10 s; a change made meanwhile is still written at once, and Stop, a restart or a crash tries the save once more and logs an error if the change is still not saved.
- **Fixed 'Preference already has a SummaryProvider set' crash in Settings on Android 16/17** — Calling `.summary = ...` or `.setSummary(...)` on preferences with active summary providers threw `IllegalStateException`. Added `Preference.setCustomSummary()` extension across `BaseSettingsFragment` to safely clear `summaryProvider = null` before assignment and guarded `IntegerSimpleMenuPreference.setSummary()`. ([#587](https://github.com/thejaustin/ShizukuPlus/issues/587))
- **Fixed 'Padding must be non-negative' crash in Settings on font/display-size changes (Android 16)** — `SettingsScreen` uses `LargeTopAppBar` with `exitUntilCollapsedScrollBehavior`. The `LargeTopAppBar` updates `heightOffsetLimit` in its layout pass (after composition), so there is a one-frame window where a previously scrolled `heightOffset` is below the new limit. The stale offset causes Scaffold to report a negative top padding, throwing `IllegalArgumentException: Padding must be non-negative`. Fix: added `LaunchedEffect(scrollBehavior.state.heightOffsetLimit)` that re-coerces `heightOffset` via the setter (which enforces `[heightOffsetLimit, 0f]`) whenever the limit changes — same pattern as `HomeScreen.kt:87`. Added belt-and-suspenders `coerceAtLeast(0.dp)` on all three `innerPadding` padding call-sites in `SettingsScreen`. ([#569](https://github.com/thejaustin/ShizukuPlus/issues/569))
- **Fixed manual `pm revoke` being silently overridden on every server restart** — `migratePermissionGrants()` was designed as a one-time backfill for apps that had a ConfigManager authorization entry but no OS-level runtime permission grant (a side-effect of a silent bug in versions prior to 2026-07-19). Running it unconditionally on startup meant that any permission manually revoked with `pm revoke <pkg> af.shizuku.plus.permission.API_V23` was re-granted moments later when the server started. The migration is now gated by a `permGrantMigrationDone` flag persisted in `shizuku.json`; it runs exactly once, marks the flag, and skips on all subsequent starts. New grants continue to be issued at connect time in `attachApplication`. ([#568](https://github.com/thejaustin/ShizukuPlus/issues/568))
- **Fixed Installer X Revived, Universal Installer X, Total Commander, and all stock `dev.rikka.shizuku:api` apps broken after r2739** — root cause: `LegacyShizukuBinderProxy` subtracted 1 from every transaction code for apps that declared `moe.shizuku.manager.permission.API_V23`, but stock-API clients already send the wire codes the generated stub expects (`= N` means `FIRST_CALL_TRANSACTION + N`), so e.g. `addUserService` (wire 12) arrived as `setSystemProperty` (wire 11). The proxy and `isLegacyOriginalShizukuApp()` are now **fully removed** — every client gets the real binder. Three wire codes that the hand-written switch in `Service.onTransact()` mis-numbers are now intercepted first in `ShizukuService.onTransact()`, decided by the parcel shape, never by caller identity: `getVersion` (code 3), `attachApplication(IBinder, String)` from API ≤ 12 (code 14), and `shouldShowRequestPermissionRationale` when the parcel carries no arguments (code 17). ([#566](https://github.com/thejaustin/ShizukuPlus/issues/566), [#567](https://github.com/thejaustin/ShizukuPlus/issues/567))
- **Fixed System Hub metrics remaining empty (all 0s) on startup** — When the server started without an immediate manager settings push, `isFeatureEnabled("ai_core_plus")` defaulted to false, returning a null `aiCorePlus` extension and causing `ServerMetricsScreen` and `ServerMetricsFragment` to display zeros for uptime, memory, and client count. Defaulted `ai_core_plus` to true alongside other core bridge features in `ShizukuService.java`, added throttled manager appId re-resolution in `checkCallerPermission()`, and wired auto-sync retries in the metrics screens. ([#597](https://github.com/thejaustin/ShizukuPlus/issues/597))

#### ADB & Connectivity
- **Adaptive Multi-Interface & IPv6 Connection** — `AdbPortProber` now resolves all candidate network host addresses (`preferredHost`, `127.0.0.1`, `::1`, and active local interface addresses like `wlan0`). Parallel probing across candidates cuts latency to ~150 ms. `AdbStarter.connectAdaptive` dynamically attempts connections across all candidate hosts with exponential backoff on refusal.
- **Adaptive Pairing Socket Connection** — `AdbPairingClient` now probes candidate hosts adaptively during TLS setup, eliminating pairing hangs on OEM skins (MagicOS, HyperOS, OxygenOS) where pairing binds to interface IPs rather than loopback.
- **A_AUTH handling after A_STLS** — `AdbClient.connect` now handles `A_AUTH` tokens/signatures received after TLS handshake instead of failing with `not A_CNXN`.
- **mDNS Resolution Hardening** — `AdbMdns` now strips IPv6 zone identifiers (`%zone`), safely handles null service hosts, verifies all active network interfaces for bound services, and performs non-blocking TCP verification for `TLS_CONNECT` services.
- **LAN Reconnect on Offline / Local Wi-Fi** — `ReconnectTrigger` no longer requires public `NET_CAPABILITY_INTERNET`, allowing Wireless Debugging to reconnect on local development LANs while preserving network-trust policy checks.
- **Eliminated Stale Port Reboot Backoff** — `AdbStartWorker` verifies `isPortOpen(savedPort, 200)` and immediately initiates mDNS discovery on attempt 0 if the port is closed, avoiding 15–30s WorkManager backoffs.
- **Fixed duplicate "Service started" activity log entries** — every ADB start path in `AdbStartWorker` called `ActivityLogManager.log()` after `AdbStarter.startAdb()` had already logged its own entry, resulting in two identical or near-identical lines per start (visible in the History tab). `startAdb()` now accepts an optional `activityLogMessage` so each call site provides its own contextual description ("direct TCP port", "force_start_wadb probe", etc.) as a single entry; the redundant worker-level log is removed.
- **Fixed boot-time ADB start being stopped if the device stays locked for more than ~3 minutes** — `AdbStartWorker` waits in the foreground for the unlock and then for the USB-debugging authorization dialog, but asked for `FOREGROUND_SERVICE_TYPE_SHORT_SERVICE`, which Android 14+ stops after about 3 minutes. Changed to `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` (no time limit, allowed from `BOOT_COMPLETED`); `SystemForegroundService` in the manifest now declares `shortService|specialUse` with the required `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`. `WatchdogWorker`'s brief heal keeps `shortService`.
- **Fixed stacked "Allow USB debugging?" dialogs when a new ADB start is triggered while waiting for the first authorization** — adbd queues a new dialog for every public-key offer and never de-duplicates them, so each reconnect added another identical prompt. ADB client now holds the socket open (up to 5 minutes) after sending the public key instead of timing out and reconnecting; `AdbStartWorker` uses `ExistingWorkPolicy.KEEP` while waiting so a subsequent enqueue doesn't cancel the live connection. ([#583](https://github.com/thejaustin/ShizukuPlus/issues/583))
- **Eliminated error notification spam on automatic reboot / Wi-Fi reconnection** — `ReconnectTrigger` and `ShizukuReceiverStarter` now verify that `WRITE_SECURE_SETTINGS` is actually granted before attempting background ADB startup, and suppress repetitive error notifications during automatic retries, preventing notification loops if the permission was revoked or device is restarting. ([#596](https://github.com/thejaustin/ShizukuPlus/issues/596))
- **Notification Anti-Fatigue & Overwhelm Protection** — Background service notifications, pairing progress alerts, update downloaders, and watchdog crash restarts are now strictly throttled with cooldowns (minimum 60s) and flagged with `setOnlyAlertOnce(true)` and silent low-priority channels, preventing sound/vibration bombardment and heads-up popup spam. Added a dedicated toggle in Settings → Startup & Behavior to allow users to completely mute watchdog crash notifications if desired.

#### Server / Observability
- **Binder transaction errors now log the failing code, uid, and pid** — when a handler in `Service.onTransact()` throws a non-security `RuntimeException`, Binder silently writes it into the reply and logs nothing server-side, so the client sees e.g. `IllegalStateException` with no server trace. `ShizukuService.onTransact()` now catches these and emits one `WARN` log with the transaction code, uid, and pid before rethrowing. `SecurityException`s (permission denials, already logged by `enforceCallingPermission()`) are rethrown unchanged with no extra log.

#### Manager App (Settings)
- **Fixed TCP mode preference icon disappearing when no restart is pending** — `maybeGetRestartIcon()` returns `null` when Shizuku doesn't need a restart, and the call-sites in `BehaviorSettingsFragment` assigned it directly to `icon`, wiping the static XML-defined icon. TCP mode now falls back to `ic_wadb_24` (wireless ADB) and TCP port to `ic_lan_24` when no restart icon is needed.
- **Fixed bug-report dialog "Wiki" and "Issues" links returning 404** — both links were constructed as children of `/releases/`, making `/releases/wiki#troubleshooting` and `/releases/issues`, which GitHub does not serve. Wiki link now points to the ShizukuPlus Knowledgebase page; Issues link points to `/issues`.
- **Fixed search result navigation not scrolling to or highlighting the preference when it lives inside a collapsed category** — when a `CollapsiblePreferenceCategory` is collapsed, its children are hidden and not present in the RecyclerView adapter. The scroll-and-highlight code searched the adapter by key and found position -1, so nothing happened. Added `CollapsiblePreferenceCategory.expand()` and call it before the position scan in `BaseSettingsFragment.onResume()` — if the target preference's parent category is collapsed, it is expanded first so the preference is visible.
- **Improved search highlight animation** — the previous animation used `alpha(1.0f)` which is a no-op (view starts at full alpha). Replaced with a `ValueAnimator` that fades a `ColorDrawable` from full opacity to transparent over 700 ms (after a 350 ms hold), with `DecelerateInterpolator` for a natural feel.
- **Fixed Settings top bar briefly showing preference name instead of section name after tapping a search result** — `navigateToSetting()` was setting `currentTitle = item.title` (e.g. "Blur UI") before committing the fragment transaction. The fragment's `onResume → updateTitle()` already sets the correct section title ("Personalization"), making the preemptive assignment both redundant and wrong. Removed the early assignment; the fragment now owns the title update entirely.
- **Modernized Service Doctor Diagnostic Dashboard** — Added an Material 3 summary status card that displays real-time overall health ("All Systems Healthy" with tertiary accent or detected issues counter with error styling), tactile "Re-run" diagnostic action button, and upgraded diagnostic check rows to containerized M3 surface cards with tonal "Fix" buttons ([#476](https://github.com/thejaustin/ShizukuPlus/issues/476)).
- **Material 3 Expressive Segmented Controls & Dynamic Two-Tone Nesting** — Upgraded `icon_style`, `icon_color_mode`, and `animation_intensity` to `SegmentedControlPreference`. Relocated the Two-Tone icon color options directly underneath `icon_style` inside `category_shape_style` and dynamically reveal/hide it based on the Two-Tone toggle.
- **Collapsible Category Lifecycle & Tint Cleanup** — Added `onDetached()` override to `CollapsiblePreferenceCategory` to unregister child change listeners and prevent memory leaks. Corrected expander chevron tint to `app:tint="?colorOnSurfaceVariant"`.
- **Dual-Stack TCP Network Guard** — Hardened `TcpNetworkGuard` to verify and disable Android 11+ `adb_wifi_enabled` global setting alongside TCP sockets when entering untrusted networks.
- **Fixed NPE crash in Compose-backed preferences on Android 16 (Issue #616)** — `SegmentedControlPreference` and `FilterChipPreference` previously cast `holder.findViewById(R.id.preference_compose_view)` directly to `ComposeView`. On devices where `itemView` itself serves as the root `ComposeView` or where ViewHolder caching returns null, this threw a `NullPointerException` on `setContent`. Both preferences now safely check `holder.itemView as? ComposeView` and `findViewById` with null-safety fallbacks. ([#616](https://github.com/thejaustin/ShizukuPlus/issues/616))
- **App Icon & Name Camouflage (Issue #615)** — Introduced `AppAliasManager` with 5 selectable launcher aliases (`.LauncherAliasClassic`, `.LauncherAliasSystem`, `.LauncherAliasTools`, `.LauncherAliasFiles`, `.LauncherAliasNotes`) paired with custom adaptive vector icons and labels, fully integrated into Settings → Personalization and synchronized with stealth mode (`hide_launcher_icon`). ([#615](https://github.com/thejaustin/ShizukuPlus/issues/615))
- **Interactive Multi-Slide Onboarding & Feature Tour** — Added an 8-slide onboarding experience (`OnboardingActivity`) for fresh installations and returning users via What's New dialog or Settings → About, highlighting M3 Expressive theming, swipe gestures, Network Trust Shield, and home layout controls.
- **Card Margin Normalization & Status Card Spacing** — Replaced initial `scaleX(0.92f)` / `scaleY(0.92f)` entrance transitions in `HomeAdapter` with linear translation and alpha fade, ensuring cards render with consistent, uniform margins on launch. Added `edgeSpacingTop` breathing room below the top app bar and independent outline stroke controls for the Server Status card and home cards.
- **Wireless ADB Port Commit & Sentry Quota Reordering** — Restricted Wireless ADB preference commits to explicit `ImeAction.Done` actions. Reordered Sentry crash filtering so daily quota increments occur strictly after exception filtering.
- **Resolved AAPT2 Barrier Syntax in Extra Steps Layout** — Replaced direct resource identifiers with unscoped syntax in `home_extra_step_required.xml` barrier references to prevent packaging failures during AAPT2 resource linking.

#### Manager App (Home)
- **Fixed compat hub card disappearing after a successful hub install** — `rebuildItems()` had an extra inner condition (`isCompanionModeEnabled() || needsAction`) inside the `ID_COMPANION` case that was not present for any other card type. This caused the compat hub card to be excluded from the item list once installed (both conditions false), even when the user had not hidden it. Removed the inner condition; the card now follows the standard hidden-set visibility logic shared by all other home cards.
- **Responsive Multi-Window Layout & Split-Screen Adaptation** — Gated two-column grid layout strictly on `screenWidthDp >= 600` instead of orientation landscape alone, preventing crushed columns when running in compact split-screen or multi-window mode on phones. Configured span size lookup so full-width status and alert banners span both columns on wide screens.
- **Prevented Server Status Unmounting on All-Cards-Hidden** — Fixed empty state logic in `HomeAdapter` and `HomeScreen` so hiding all customizable cards does not replace the entire RecyclerView with a placeholder, preserving the critical Server Status and Authorized Apps cards.
- **Screen Reader (TalkBack) Move Actions & Haptics** — Fixed `HomeEditMode.moveCardCallback` to persist card order via `persistCardOrder()` and synchronize data via `updateData()`, while providing accessibility announcements and tactile segment ticks. Mirrored accessibility delegates onto the drag handle itself and enabled focusability. Added haptic feedback and dynamic accessibility descriptions for card visibility toggles and wireless ADB buttons.
- **Preserved Edit Mode Long-Press on Inactive Cards** — Kept card container roots enabled even when the Shizuku service is not running, ensuring long-press gestures to enter Edit Mode remain accessible across all cards.
- **Eliminated False Haptic Feedback on List Scrolling** — Removed raw `ACTION_DOWN` haptic triggers in `MotionUtils.applySpringTouch()`, ensuring cards only vibrate on explicit user clicks rather than incidental finger contact during vertical scrolling.
- **Responsive Tablet Grid Span Consistency** — Configured the Authorized Apps banner card (`ID_APPS`) to span both columns alongside the Server Status card on tablets and wide landscape displays.
- **Prevented Text Truncation and Overlaps Under Large Font Scaling** — Migrated text containers across 6 home cards (`home_manage_apps_item.xml`, `home_terminal.xml`, `home_device_control_item.xml`, `home_permission_manager_item.xml`, `home_learn_more.xml`, and `home_app_backup_item.xml`) from `match_parent` to `0dp` with `layout_weight="1"` inside horizontal layouts. Added ConstraintLayout barriers to `home_extra_step_required.xml` to avoid text collisions under 130%–200% font scaling.
- **Respect System Accessibility "Remove Animations" & User Preferences** — Checked `ValueAnimator.areAnimatorsEnabled()` and `isExpressiveAnimationsEnabled()` across `ShizukuSettings.getAnimationDurationScale()`, collapsing animation durations to 0 for users with system animations or expressive animations disabled.
- **Hardened TopAppBar Dimensions and Insets** — Added safe bounds guards (`.coerceAtLeast()`) on expanded TopAppBar height calculations and applied horizontal `safeDrawing` insets to prevent action button clipping by display cutouts or system navigation in landscape. Added vertical scrolling to `HomeEmptyState`.

#### Manager App (Watchdog / Notifications)
- **The Watchdog and live activity now share a single notification** — Live activity is now shown only in the Watchdog's notification, so it needs the Watchdog on. Turning the Watchdog off removes that notification.
- **The Watchdog switch in Settings now shows the stored setting** — even when the service is stopped, the switch shows whether the Watchdog is enabled, and its summary updates live to say "On, not running right now" (e.g. after background start restrictions).
- **A quick Watchdog recovery no longer posts a crash notification** — if the Watchdog restarts the server and it comes back within 60 seconds, the recovery is logged to the activity history without popping a heads-up crash notice. Repeated crashes within the stability window still post the notification.
- **A new install now tells you if battery optimization still restricts the Watchdog it turned on** — when the new-install default turns the Watchdog on and the app is still not exempt from Android's battery optimization (Device Hardening is off, or its exemption did not take), Shizuku+ writes this to the activity log and posts one notification; tapping it opens Android's request to exempt the app.
- **The Watchdog now clears the extra background restrictions some phones add on top of battery optimization** — Samsung's Deep sleeping apps, Xiaomi's autostart, and the background-activity and standby-bucket limits. What Device Hardening allows is undone at every start, and anything that cannot be undone is named in one notification that opens the setting to fix it.

### ✨ Features

#### Setup / Home Cards
- **WADB and ADB cards now reflect Shizuku's running state** — the Wireless ADB and (wired) ADB ViewHolders previously received `null` service data, so they could never adapt their UI after Shizuku started. The adapter now passes the live `ServiceStatus` to both ViewHolders, and each `onBind()` detects whether Shizuku is already running via that method. When running: WADB button label changes to "Reconnect" and the description confirms active status; ADB description similarly updates to reflect the active session. This makes all home cards consistently state-aware.
- **Root card adapts for Samsung SystemUID escalation mode** — when "Samsung System UID Escalation" is enabled and the device is not rooted, the root card now shows a Samsung-specific description instead of the generic Magisk/Sui text. The conditional check is in `onBind()` so it updates if the user toggles the setting without restarting the app.
- **Compat hub card gains Uninstall button in installed state** — previously both action buttons (`button1`/`button2`) were hidden after the hub was installed, leaving the card as a dead-end with no actions. The uninstall button is now shown in the installed state, keeping the card actionable. Card title and descriptions also clarified: installed → "Compat Hub Active" with a list of compatible apps; not-installed → explains most apps use the standard Shizuku API and that the hub bridges compatibility.

### 🌐 Localization
- **Completed Simplified Chinese translations for all new strings** — 20 recently added strings (wireless ADB reconnect, Samsung root description, TCP port randomization, sync peer settings) now have accurate zh-CN translations, closing the gap introduced by recent feature additions. Incorporates and extends the community translation work from PR #404.

### 🎨 UI / Visual Polish

#### Changelog
- **New "Timeline" changelog style, now the default** (Settings → Personalization → Changelog style switches back to "Classic"; existing users see a one-time style picker with previews inside What's New, and the changelog re-renders live as they choose) — releases sit on a vertical rail with a glowing node each, newest open and older folded. Changes are grouped into tonal cards (Features, Fixes, UI & polish, Docs, Other) with icon chips, long sections fold behind "Show more", inline `code` renders as chips, and recent releases show relative dates ("2 days ago"). Latest / Installed / Pre-release / New badges and a version summary card sit on top. Filter by change type, sort by newest, oldest or most changes, and older releases load as you scroll. Design inspired by Morphe Manager.

#### Activity Log
- **Filter and sort the activity log** — filter chips by event type (Start, Stop, Permission, App, Watchdog, System) and a sort menu (newest, oldest, by app).
- **Restored the hollow outlined notification/themed icon** — the briefly enlarged filled version is gone; the icon matches Material colours in the notification shade again.
- **Redesigned activity log** — each entry now shows a colour-coded event type (start, stop, permission, app, watchdog, system) with a tonal app icon and accent bar. Shizuku now also logs when an app connects, requests permission, or binds a user service.
- **Haptics and motion polish** — Start/ADB buttons give a tap, onboarding switches use proper on/off haptics, and the status-dot pulse now respects the expressive-animations setting.

#### Edit Mode
- **Haptic feedback when entering and exiting card edit mode** — long-pressing any home card to enter drag-to-reorder mode now fires a `gestureStart` haptic; exiting edit mode (tap outside, back button, or done) fires `gestureEnd`. Previously entering edit mode was silent.

#### Card Drag-to-Reorder
- **Dramatically improved drag-to-reorder haptics, animations, and tactile feel** — the previous drag implementation used a subtle lift (1.04× scale, `DecelerateInterpolator`), a barely-noticeable spring-back on drop (`OvershootInterpolator(0.8f)`), and fired haptic on the wrong view (`target` instead of the dragged card). Replaced with:
  - **Lift**: 1.06× scale + 24dp elevation + 0.96 alpha, using M3 "emphasized" easing (`PathInterpolatorCompat(0.2, 0, 0, 1)`) over 180 ms — the card visibly rises off the surface.
  - **Per-move haptic**: `HapticUtils.segmentTick()` fired on the dragged card's view on every position swap — each reorder step has a distinct tactile tick.
  - **Drop (clearView)**: `OvershootInterpolator(2.2f)` over 350 ms — the card springs back with a satisfying overshoot before settling; `gestureEnd` haptic fires unconditionally on release.
  - **gestureEnd()** added to `HapticUtils`: uses `GESTURE_END` on API 30+, falls back to `LONG_PRESS` on older devices.

#### Watchdog
- **The Watchdog is now on for new installs** — with it off, nothing restarted the server after it stopped unexpectedly, for example when adbd restarts on Android 12 or later and takes an ADB-started server with it. A new install now turns the Watchdog on the first time the server starts (not before: until then there is nothing to watch, and no Watchdog notification appears), and Settings shows it on from the start, so it can be turned off beforehand. An update keeps the setting it had: if you never changed the switch, the Watchdog stays off. A settings backup that has no Watchdog setting restores it as off.

### 📖 Documentation
- **Added fork migration guide** — `FORK_MIGRATION.md` provides an AI-assisted migration prompt (contributed by [@djbclark](https://github.com/djbclark)) for developers rebasing their own Shizuku forks onto Shizuku+, plus Shizuku+-specific tips covering the API submodule boundary, explicit AIDL transaction codes, and ProGuard keep requirements. Linked from `CONTRIBUTING.md`. ([#562](https://github.com/thejaustin/ShizukuPlus/issues/562))

---

## [v13.7.0.r2737 — Stable Release]

### 🐛 Bug Fixes

#### Server / Service
- **Fixed Android 16 ART VerifyError crashing rish, SU Bridge, and all third-party Shizuku connections** — R8 9.4 (AGP 9.4, new in v13.7.0) transforms `ProcessObserverAdapter` and `UidObserverAdapter` (from `dev.rikka.hidden:compat`) differently from R8 8.x, producing bytecode that Android 16's eager class verifier rejects for the entire DEX. Added `-keep { *; }` rules for both adapter classes so R8 emits the original library bytecode unchanged. ([#537](https://github.com/thejaustin/ShizukuPlus/issues/537))
- **Broadened Android 16 VerifyError fix to cover all `rikka.hidden.compat.adapter.*` classes** — the initial fix kept only `ProcessObserverAdapter` and `UidObserverAdapter`; a third adapter class (obfuscated as `e42`) still failed ART verification on Samsung One UI 8.5 (Android 16). Changed the ProGuard rule from two named keeps to `-keep class rikka.hidden.compat.adapter.** { *; }` so every hidden-API adapter is emitted unchanged by R8. ([#544](https://github.com/thejaustin/ShizukuPlus/issues/544))
- **Completed Android 16 VerifyError fix by targeting the shell module's separate R8 pass** — the previous two fixes added the `-keep` rule to `manager/proguard-rules.pro`, but class `e42` (identified by a stable `r8-map-id` across all builds) was not in the manager's R8 pass. The `shell/` module compiles independently: its R8 output is `rish_shizuku.dex`, bundled as an asset and loaded at runtime via `BaseDexClassLoader`. The shell's own `proguard-rules.pro` had `-repackageclasses` (producing the short name `e42`) but no keep rule for `rikka.hidden.compat.**`. Added `-keep class rikka.hidden.compat.** { *; }` to `shell/proguard-rules.pro` (covering all subpackages, not just `adapter.**`, since the exact hidden-stub-extending class may be anywhere in the library). ([#537](https://github.com/thejaustin/ShizukuPlus/issues/537), [#544](https://github.com/thejaustin/ShizukuPlus/issues/544))

#### Manager App (UI)
- **Fixed "Padding must be non-negative" crash on Samsung S24 Ultra and other devices with collapsible home bar** — when toggling one-handed mode or OneUI theme while the app bar was scrolled down, `heightOffset` (the scroll position of the collapsing bar) was not automatically coerced to the new `heightOffsetLimit`. The stale offset caused the next Compose frame to compute a negative Surface height which propagated as a negative top inset, throwing `IllegalArgumentException: Padding must be non-negative`. After updating `heightOffsetLimit` the existing `heightOffset` is now immediately re-coerced via its own setter. ([#556](https://github.com/thejaustin/ShizukuPlus/issues/556))
- **Fixed Settings page appearing blank after ShizukuPlus has been in the background for a long time** — when the Settings activity was killed by Android and recreated, the Fragment Manager could fail to reattach the restored `SettingsFragment` to the Compose-managed `AndroidView` container before `onContainerCreated` fired. The previous guard (`savedInstanceState == null`) skipped adding a fresh fragment on the assumption that Fragment Manager would restore it, but the restore silently failed, leaving the container empty. Changed to check `findFragmentById == null` only: if the FM restored the fragment it is already non-null (no duplicate add); if not, a fresh fragment is added so the page is never blank. ([#551](https://github.com/thejaustin/ShizukuPlus/issues/551))
- **Fixed appearance settings crash** (`IllegalStateException: Preference already has a SummaryProvider set`) — `fixDeprecatedListPreferenceSummaries` could try to install `SimpleSummaryProvider` on a `rikka.preference.SimpleMenuPreference` that already had one installed (from its `useSimpleSummaryProvider="true"` XML attribute), crashing the Appearance fragment on open. Added a `summaryProvider == null` guard to skip already-initialized preferences. Also removed `useSimpleSummaryProvider="true"` from the `custom_accent` preference (which was silently overriding the fragment's hand-crafted `"Violet has been applied"` summary text with the raw entry key). ([#529](https://github.com/thejaustin/ShizukuPlus/issues/529))
- **Fixed home screen settings/help icons hidden behind the status bar on Xiaomi HyperOS (OS 15)** — `WindowInsets.statusBars` reports 0 on some Xiaomi devices, collapsing the top bar height and placing the icons under the real status bar where they can't be tapped. Changed to `WindowInsets.safeDrawing` (`systemBars ∪ displayCutout`) which correctly returns the top inset on all OEMs. ([#529](https://github.com/thejaustin/ShizukuPlus/issues/529))
- **Fixed battery optimization snackbar persisting after the user grants the exemption** — `checkBatteryOptimization()` was only called in `onCreate()`, so returning from system settings never cleared the snackbar. Now called in `onResume()` as well. ([#535](https://github.com/thejaustin/ShizukuPlus/issues/535))
- **Fixed settings search results showing no icons** — `SettingsSearchEngine` now reads `android:icon` from preference XML; `SearchResultItem` renders the icon on the left when present. TCP mode and all other preferences with icons now display correctly in search. ([#540](https://github.com/thejaustin/ShizukuPlus/issues/540))

### 🐛 Bug Fixes (Boot / Samsung)
- **Fixed Shizuku failing to start on boot on Samsung One UI 6/7/8 devices** — Samsung's firmware aggressively resets `adb_wifi_enabled` to 0 on boot, sometimes multiple times in quick succession. The `AdbStartWorker` now detects these firmware-originated resets (distinguished from genuine auth failures) and retries re-enabling wireless debugging up to 4 times with exponential backoff (300 ms × reset count) before falling through to the normal auth path. Non-Samsung devices are unaffected. Also increased the initial stabilization delay from 1.5 s to 3 s on Samsung to reduce the chance the firmware resets the setting before our first write is processed. ([#545](https://github.com/thejaustin/ShizukuPlus/issues/545))

### 🌍 Localization
- **Complete Korean (ko) translation applied across all modules** — community contribution by @lightcorejs777: manager `strings.xml` expanded from ~187 to ~1290 strings (full coverage), new `arrays.xml`, new core/ui `strings.xml` + `arrays.xml` (773 strings), and new compat `strings.xml`. All format placeholders (`%1$s`, `%d`) preserved and verified. ([#554](https://github.com/thejaustin/ShizukuPlus/issues/554))

### 🔒 Security
- **Added "Randomize TCP Port" action in Behavior settings** — tapping the new preference picks a random port in the IANA private range (49152–65535), which avoids the commonly-scanned ranges (e.g. 5555) and large-scan alarm thresholds. Visible only when TCP mode is enabled; hidden in root mode and on non-TLS devices. Respects the existing restart-confirmation flow if Shizuku is running. ([#518](https://github.com/thejaustin/ShizukuPlus/issues/518))

### 🔒 Security (TCP)
- **Added "Auto-close TCP port on stop" setting in Behavior → Network** — when enabled, disabling Shizuku (or an unexpected crash) automatically writes `adb_wifi_enabled = 0`, closing the ADB wireless debugging listener and the TCP port it was bound to. Visible only when TCP mode is on; hidden in root mode and on non-TLS devices. Off by default. ([#518](https://github.com/thejaustin/ShizukuPlus/issues/518))

### 🔧 Features (Overlay Bridge)
- **Overlay Bridge automatically bypasses the One UI 7+ mandatory theme setup wizard** — on Samsung devices running Android 15 / One UI 7+ (API 35+), enabling an overlay via `IOverlayManagerPlus.setOverlayEnabled()` now also writes `settings/system/current_sec_active_themepackage` immediately after a successful enable. This skips the one-time Samsung setup wizard that would otherwise interrupt the theming flow in Hex Installer. The bridge prefers the calling app's package name (e.g. `project.vivid.hex.nx`) and falls back to the overlay package name. A new explicit `setActiveThemePackage(String)` AIDL method is also available for theming engines that want manual control. No-op on non-Samsung devices. (Community research by @Bingblop, [#533](https://github.com/thejaustin/ShizukuPlus/issues/533))

### 🎨 UI / Visual Polish
- **Tinted copy and regenerate icons in the Home Automation "View Intents" sheet with `colorPrimary`** — the icons defaulted to `colorOnSurfaceVariant` (grey), making the interactive copy and regenerate-token buttons look inactive. Both end icons (copy) and start icon (regenerate) now use the app's primary accent color. ([#542](https://github.com/thejaustin/ShizukuPlus/issues/542))
- **Replaced full-screen settings search bar with an inline search experience** — the previous `SearchBar(active=true)` composable expanded to fill the entire screen ("monolith" look on Samsung One UI 8.5). The search icon now transforms the `TopAppBar` into a back button + inline `TextField`; results appear in the content area below. Eliminates the full-screen overlay and works predictably across OEM launchers. ([#538](https://github.com/thejaustin/ShizukuPlus/issues/538))
- **Reduced app-list horizontal padding from 52dp to 16dp (phone) / 24dp (tablet)** — items now extend naturally toward bezels matching Material3 and Samsung One UI spec; applies to every row in the Managed Apps screen, the Toggle-All card, the search field, and the filter chip strip.
- **Fixed Toggle-All card width not matching the app list items** — the Toggle-All card in the Managed Apps screen kept 24dp content padding after the margin reduction, so its text started 40dp from the screen edge while the icon in each row started at 16dp. Now uses `@dimen/margin_horizontal` content padding and no horizontal margins, making the card span the full list width and its content align with the row icons. ([#539](https://github.com/thejaustin/ShizukuPlus/issues/539))
- **Fixed section-group headers misaligned with list items** — `list_section_header.xml` used an asymmetric `paddingStart=4dp` / `paddingEnd=16dp`; both are now `@dimen/margin_horizontal` so header labels align with the icon leading edge on Root Compatibility, Device Control, and Permission Manager screens.
- **Replaced deprecated `TopAppBarDefaults.largeTopAppBarColors()`** with the unified `topAppBarColors()` in `SettingsScreen.kt` — `largeTopAppBarColors` was deprecated in Material3 1.3; `topAppBarColors()` is the single replacement for all app bar variants.

### 🔧 Features
- **Device Control home card is now off by default and gated behind an experimental toggle** in Feature Hub → Experimental. Enabling shows a confirmation dialog; disabling works immediately. The card was always hidden for users until they explicitly opt in.
- **App Backup home card is now hidden by default** — it opts out of the generic hidden-card set and instead uses a dedicated `show_backup_home` boolean that starts `false`. The card appears in Home edit mode with an eye toggle, and the "Restore cards" bulk-restore action re-enables it. Not experimental-gated.
- **Feature Hub "Experimental" section is no longer permanently hidden** — `android:visible="false"` on `category_developer` in `settings_shizuku_plus.xml` was preventing ALL experimental features from being reachable. Removed that attribute so developers and testers can access Window Manager+, AI Bridge, Display Tuner, Device Control, and all other experimental toggles without a separate developer-options workaround.

### 🐛 Bug Fixes
- **Fixed Device Control home card not appearing immediately after being enabled in Feature Hub** — `HomeActivity`'s `SharedPreferences` listener was missing `KEY_DEVICE_CONTROL_HOME_ENABLED`, so navigating back from Settings did not trigger a home-list refresh. Card now appears as soon as the toggle is flipped.

## [v13.7.0.r2664 — Stable Release]

> **Note:** This release was previously labelled `v14.0.0` — that numbering was incorrect; ShizukuPlus tracks upstream Shizuku version numbers. The correct identifier for this build is `13.7.0.r2664` (upstream Shizuku 13.7.0, build r2664). GitHub tags `v14.0.0.r2663–v14.0.0.r2668` remain for backward compatibility with existing installs.

> **Major release** — Shizuku+ 13.7.0 brings a full Material 3 Expressive UI overhaul, compileSdk 37 / AGP 9.4 / Gradle 9.7 build infrastructure, 100% Ukrainian and Brazilian Portuguese localizations, and 30+ bug fixes across the server, manager UI, and Plus APIs. Minimum Android remains API 24 (Android 7); fully tested through Android 17 / One UI 9.

### 🔧 Build / Infrastructure
- **Upgraded AGP to 9.4.0, Gradle to 9.7.1, compileSdk to 37, targetSdk to 36, buildToolsVersion to 36.0.0** — required by Compose BOM 2026.08.00 (→ Compose 1.12.0 requires AGP 9.1.0+ and compileSdk 37); enables Android 16 / One UI 9 readiness.
- **Fixed release notes major/critical release tags pointing to non-existent or deleted tags** — `MAJOR_RELEASE` updated to `v13.6.0.r2551` (latest stable), `CRITICAL_RELEASE` updated to `v13.6.0.r2647`. Fixes 404 errors on changelog links reported in [#532](https://github.com/thejaustin/ShizukuPlus/issues/532).

### 🌍 Localization
- **Completed Ukrainian (uk) translation to 100%** — all manager strings translated.
- **Completed Brazilian Portuguese (pt-rBR) translation to 100%** — all manager strings translated; fixed XML well-formedness error (`<br>` outside CDATA in `dialog_adb_wifi_disconnected_warning`).

### 🐛 Bug Fixes

#### Server / Service
- **Fixed server crashing on Android 9 (API 28) with `NoClassDefFoundError: android/provider/DeviceConfig`** — `disablePhantomProcessKiller()` had a direct static-call reference to `DeviceConfig.setProperty()` (API 29+). ART on API 28 resolves all class references during bytecode verification, before the `SDK_INT < 31` guard can execute; R8 inlining made it worse by placing the reference in `<init>`. Changed the call to `Class.forName()` reflection, eliminating the direct class reference entirely. `ClassNotFoundException` from `Class.forName` extends `Exception` and is caught; `NoClassDefFoundError` (which was thrown) extends `Error` and was not. ([#527](https://github.com/thejaustin/ShizukuPlus/issues/527))
- **Fixed Shadow Binder `getPackageUid()` returning 0 (root UID) for hidden packages** instead of -1 (Android's "package not found" sentinel) — apps checking whether a hidden package is installed received UID 0 (system/root) and treated it as installed, or had completely wrong assumptions about the owner. ([#444](https://github.com/thejaustin/ShizukuPlus/issues/444))
- **Fixed Shadow Binder IPackageManager intercepts matching unrelated Binder calls** when the `TRANSACTION_*` field initialization via reflection fails (rare on unusual vendor ROMs) — the -1 sentinel value used as "not initialized" could accidentally match valid transaction codes on those devices, intercepting calls from unrelated apps and returning spoofed data.
- **Re-verified the shell/rish consent re-implementation (`32382e89`) across every client type** — rish/shell, root/su, normal app clients, and Dhizuku clients each go through their own already-uid-verified path; no remaining spoofing or persistence gap found. Fixes "Allow always" not persisting ([#420](https://github.com/thejaustin/ShizukuPlus/issues/420)) and the underlying re-implementation request ([#416](https://github.com/thejaustin/ShizukuPlus/issues/416)).
- Fixed a stale code comment in `ShizukuService.checkCallerPermission()` still describing the deleted notification-based shell-consent flow.
- **Fixed the build.prop Redirection module silently doing nothing** — it staged its writable shadow copies under `/data/adb/shizuku/` (0700 root), which the server (shell UID 2000) can't create or write, so the `mkdirs`/copy failed *and* the command path was still rewritten to that dead location. Shadows now stage in `/data/local/tmp/shizuku_proxy`, and the original path is only rewritten once the writable copy actually exists. ([`ed188594`](https://github.com/thejaustin/ShizukuPlus/commit/ed188594))
- **Fixed Firewall Success Mocking never applying a real rule for per-app blocks** — one of three duplicate `iptables --uid-owner` handlers passed `POLICY_ALLOW_METERED_BACKGROUND` (value 4) to `setUidPolicy`, which is the *opposite* of a restriction and throws `IllegalArgumentException` on modern AOSP, so no policy was ever set. The three handlers are consolidated into a single `mapIptablesToNetworkPolicy` helper using the correct reject value. ([`ed188594`](https://github.com/thejaustin/ShizukuPlus/commit/ed188594))

#### Plus Feature APIs (Device Control, App Backup, Storage Proxy)
Hardening pass on the newly-added privileged Binder services, which are reachable by untrusted third-party callers across the Shizuku IPC boundary. Found via multi-agent static analysis, not field reports.
- **Fixed a Java compile error that broke the build** — `ShizukuSettings` declared `isStealthModeEnabled()`/`setStealthModeEnabled()` twice (a stale May copy plus the current one wired into `syncAllPlusFeaturesToServer`); duplicate methods in the same class don't compile, so `HEAD` did not build. Removed the stale copy.
- **Added package-name validation on every `run-as`-backed data path** — `BackupRestorePlus` (external/OBB backup + restore) and `StorageProxy` (`tarDirectory`/`restoreTarDirectory`) previously passed the caller-supplied package straight to `run-as` after only a null/blank check, letting a caller target an arbitrary *debuggable* app's private data. All now gate on a shared `InputValidationUtils.isValidPackageName` whitelist (`[a-zA-Z]...` dotted segments) that rejects path traversal, shell metacharacters, and option injection.
- **Removed `edl` (Emergency Download) from the reboot whitelist** — `DeviceControlPlus.reboot()` accepted `edl`, which drops the device into a vendor flash mode most users can't exit without a PC + firmware. Exposing that across an untrusted Binder boundary is a bricking foot-gun; the whitelist is now `recovery`/`bootloader`/`fastboot`/`quiescent`.
- **Fixed `clearAppData` reporting success even when it failed** — it awaited the `IPackageDataObserver` callback but ignored the `succeeded` argument and returned `true` after the timeout regardless. It now returns `true` only if the observer actually reported success in time, otherwise falls through to the `pm clear` fallback instead of lying to the caller.
- **Fixed potential pipe-buffer deadlocks in tar streaming** — the backup `pipe()` and both restore extractors could hang if a chatty child (verbose `tar` warnings) filled its stderr/stdout pipe buffer while the parent was blocked copying the other stream. Added a `drainQuietly` daemon-thread drain on the non-data stream.

#### Manager App (UI)
- **Fixed home screen header bar (stop/settings/help buttons) obscured by the status bar on Android 17+** — the topBar `Surface` used `windowInsetsPadding(WindowInsets.statusBars)` inside the Scaffold's `topBar` slot. Compose Material3 1.4+ consumes `contentWindowInsets` before composing all Scaffold slots including `topBar`, so `WindowInsets.statusBars` inside that slot resolves to 0 and the action icons render behind the status bar. Fixed by using explicit `padding(top = statusBarPadding)` where `statusBarPadding` is captured before the Scaffold (from the root composition's unmodified insets). ([#528](https://github.com/thejaustin/ShizukuPlus/issues/528))
- **Fixed manager crash when opening Permission Manager or Device Control via Explode transition on Android 16+** — `PermissionManagerActivity`, `DeviceControlActivity`, and `SystemHubActivity` all called `WindowCompat.setDecorFitsSystemWindows(window, false)` after `AppActivity.onCreate()` had already called `enableEdgeToEdge()` (which sets the same flag). The conflicting calls produced inconsistent window state during the Explode enter/exit transition, crashing on API 36+. Removed the redundant calls and left explanatory comments. ([#529](https://github.com/thejaustin/ShizukuPlus/issues/529))
- **Fixed AMOLED+ mode not applying in Permission Manager, Device Control, and System Hub screens** — those three activities called `AppTheme()` without the `isAmoledPlus` parameter, so AMOLED+ rendered grey instead of pure black on those screens.
- **Fixed monochrome launcher icon rendering as a sparse outlined ring** under Pixel Launcher's "minimal icons" / themed-icon mode — the monochrome drawable used a stroke-only hexagon path; the single tint color Android applies in monochrome mode turned it into a thin outline. Replaced with a filled hexagon silhouette so the icon renders as a solid, legible shape. ([#530](https://github.com/thejaustin/ShizukuPlus/issues/530))
- **Settings scroll-snap uses `spring(DampingRatioNoBouncy, StiffnessMedium)`** — the snap animation that flicks the collapsing settings/home header fully open or closed now uses a well-tuned stable spring; replaced the M3E `motionScheme.defaultSpatialSpec()` call which was `@InternalComposeApi` in Material3 1.4.0 stable and caused compile errors in external modules.
- **Fixed AMOLED mode showing grey search menu and surfaces** — all six surface-container tone-scale tokens (`colorSurfaceContainer`, `High`, `Highest`, `Low`, `Lowest`, `Dim`) are now forced to pure `#000000` in both `ThemeOverlay.Black` (XML View system) and `AppTheme.kt` (Compose). Previously near-black values like `#0D0D0D` and `#111111` were visibly grey on high-contrast OLED panels, causing the SearchBar suggestion pane, settings-search card header, and home screen cards to stand out against the pure-black background. ([#496](https://github.com/thejaustin/ShizukuPlus/issues/496))
- **Fixed Start on Boot getting silently re-enabled** after a Samsung One UI backup/restore or app-data partial clear — `syncStartOnBootDefaultIfNeeded()` previously called `setStartOnBoot(true)` unconditionally whenever the migration flag was missing, overwriting the user's explicit "off" preference. It now reads `getComponentEnabledSetting()` first and only promotes `DEFAULT → ENABLED`; an already-`DISABLED` component is left alone. ([#516](https://github.com/thejaustin/ShizukuPlus/issues/516))
- **Fixed AMOLED home screen cards showing dark grey instead of near-black** — `ThemeOverlay.Black` set `colorSurfaceContainerHigh` to `?colorSurfaceContainer`, but `colorSurfaceContainer` was not declared in that overlay, so the `?attr` reference resolved to the base M3 dark palette value (~`#1D1D22`) rather than near-black. All six surface/container tone-scale tokens are now pinned explicitly in the overlay (`colorSurfaceContainer = #0A0A0A`, `High = #0D0D0D`, `Highest = #111111`), matching the corresponding values in `AppTheme.kt`'s `colorScheme.copy()` so XML View and Compose surfaces stay consistent. Affects home cards, the settings-search card header, and the SearchBar suggestion pane. Continued follow-up to ([#496](https://github.com/thejaustin/ShizukuPlus/issues/496)).
- **Fixed settings dropdown categories re-showing hidden items after a collapse+expand cycle** — preferences hidden conditionally via direct `isVisible = false` (root-mode-only `tcp_mode`/`tcp_port` in Behavior settings; `icon_color_mode` for non-Two-Tone icon styles; `edge_to_edge` on API 35+; `blur_ui` on API < S) were not tracked in `CollapsiblePreferenceCategory.unavailableChildKeys`, so `updateChildren()` on the next expand/collapse cycle restored them. All fragment-level conditional hides are now routed through `setChildAvailable()`. Also added an animation guard (`isAnimating`) to `CollapsiblePreferenceCategory` that blocks fast double-taps from flipping the arrow mid-animation, and cancels any running animator before syncing rotation state on ViewHolder rebind.
- **Fixed Shizuku+ failing to start on Android 17 QPR1 (API 37)** — Google began redacting `Settings.Global.ADB_ENABLED` to `0` for third-party apps in this release, causing every ADB-enabled check to report "USB debugging not enabled" even when it was. `EnvironmentUtils.isAdbEnabled()` now returns `true` on API 37+ when the setting reads 0, matching the approach taken in the upstream Shizuku fork. Fixes all four callsites: `AdbStarter.stopTcp`, `StartWirelessAdbViewHolder` button handler, `SettingsHelper.launchOrHighlightWirelessDebugging`, and `AdbStartWorker` boot delay. ([#508](https://github.com/thejaustin/ShizukuPlus/issues/508))
- **Fixed off-main-thread Compose state mutation in the Device Control screen** — `LaunchedEffect` read 16 device values on `Dispatchers.IO` and wrote them straight into Compose state from that background thread. Values are now collected into locals off-main and applied inside a `Dispatchers.Main` block (with `isLoading` reset on Main too), per the project's main-thread state convention.
- **Fixed compile error in `PermissionManagerScreen.kt`** — `return@onToggle` inside the `onToggle` lambda is an unresolved label in Kotlin 2.2.x (stricter label resolution for non-inline function parameters). Replaced the early-return pattern with an explicit `if (app != null)` guard, which is semantically identical.
- **Fixed compile errors caused by M3E (`@InternalComposeApi`) APIs in Material3 1.4.0 stable** — `ExperimentalMaterial3ExpressiveApi`, `MotionScheme`, and the `MaterialTheme(motionScheme=...)` overload are all `internal` in the stable 1.4.0 artifact and cannot be accessed from external modules. Removed `@OptIn(ExperimentalMaterial3ExpressiveApi::class)` annotations and replaced `MotionScheme.expressive()` / `motionScheme.defaultSpatialSpec()` calls with stable equivalents (`AppTheme.kt`, `HomeScreen.kt`, `SettingsScreen.kt`).
- **Fixed `<br>` XML well-formedness error in `values-pt-rBR/strings.xml`** — the `dialog_adb_wifi_disconnected_warning` translation used a bare `<br>` tag outside a CDATA section, causing `mergeResources` to fail. Wrapped in `<![CDATA[...]]>` matching the English original.
- **Fixed `Shizuku.newProcess()` returning null on certain chipsets (MediaTek MT6833 and others) causing NPE crashes** in the Fake ADB client handler, ADB proxy service, compat hub installer, and the Shizuku stock-server detection — all callers now handle null explicitly with clear error messages. ([#418](https://github.com/thejaustin/ShizukuPlus/issues/418))
- **Fixed the wireless ADB card missing its icon** — `ic_wadb_24` referenced in the layout but absent from the drawable directory; created the Material Symbols wifi-style vector in the correct 960×960 format. ([#447](https://github.com/thejaustin/ShizukuPlus/issues/447))
- **Fixed 4 home cards with no press animation** — `AutomationViewHolder`, `ShizukuCompanionViewHolder`, `StartStockShizukuViewHolder`, and `AdbPermissionLimitedViewHolder` were missing `applySpringTouch()`; tap feedback was absent for these cards. ([#450](https://github.com/thejaustin/ShizukuPlus/issues/450))
- **Fixed App Backup home card ignoring the icon shape style setting** — its icon always showed the default shape regardless of the user's zen/modern/classic/squircle/cut preference.
- **Fixed the Scripting screen "+" menu item always visible** even when the snippet list was empty — it's now hidden until the first snippet is saved, replaced by the empty state's own action button. ([#437](https://github.com/thejaustin/ShizukuPlus/issues/437))
- **Fixed authorized-apps count briefly showing "0" on cold start** — `HomeState.grantedAppCount` now starts as `null` (not loaded) instead of `0`, so the home screen shows a loading state instead of a wrong count before the real value arrives. ([#424](https://github.com/thejaustin/ShizukuPlus/issues/424))
- **Fixed appearance settings (icon style, shape style, expressive shapes) not visually applying until navigating away and back twice** — home screen cards now rebind synchronously on `onResume()` and also respond to a `SharedPreferences` listener while in the back stack, so changes are reflected immediately when returning from Personalization settings.
- **Fixed Terminal (rish) card hidden when service is not running** — the card was gated on `adbPermission` (service running + full ADB access), making it invisible to new users before they'd ever started the service. It now shows whenever the visibility toggle is on (default), showing a "service not running" disabled state, so users can discover the rish setup option at any time.
- **Fixed edit mode having no explicit exit control** — the home screen "Arrange Cards" mode previously required users to discover the back gesture to exit; a "Done" button now appears in the top bar action area when edit mode is active. Edit mode title updated to "Arrange Cards" with a shorter hint subtitle.
- **Fixed Wireless ADB discovery failing silently without Wi-Fi (5G/cellular data & offline)** —
  - Added `AdbPortProber` to probe local loopback (`127.0.0.1:5555`, cached port) via fast TCP socket connect, enabling instant 1-tap start without Wi-Fi when ADB TCP mode is active.
  - Fixed `EnvironmentUtils.isWifiRequired()` blocking cellular/5G background auto-reconnect (`AdbStartWorker`) even when port 5555 is already listening.
  - Added proactive network diagnostic banner and Mobile Hotspot launcher button to `AdbDialogFragment` and `AdbPairDialogFragment` explaining that Android disables mDNS on cellular and guiding users to enable Mobile Hotspot to use Wireless Debugging over 5G.
  - Added live loopback polling to `AdbDialogFragment` so it automatically connects as soon as port 5555 or hotspot becomes active.
- **Fixed Watchdog unable to recover from a full process freeze** (Samsung One UI "Sleeping apps" and similar OEM freezers kill the entire manager process on screen lock, taking Watchdog down with it) — added an external `AlarmManager`-based re-arm (`WatchdogAlarmReceiver`, every 15 min) that's dispatched by the system rather than anything inside the frozen process, so it can restart the service even after a full process kill. Mitigation, not a complete fix — see the [Watchdog wiki section](https://github.com/thejaustin/ShizukuPlus/wiki/Service-Connection#watchdog). ([#415](https://github.com/thejaustin/ShizukuPlus/issues/415), [#417](https://github.com/thejaustin/ShizukuPlus/issues/417))
- **Fixed Watchdog alarm re-arm silently failing to revive the service while the device is locked on Android 15+** — Android 15 tightened `startForegroundService()` restrictions in `BroadcastReceiver` callbacks while the screen is locked, causing `WatchdogAlarmReceiver` to silently drop the restart on API 35+ devices. The alarm receiver now routes the service start through an expedited WorkManager one-shot worker on API 35+ so WorkManager's own `SystemForegroundService` (declared with `shortService` type) provides the foreground-state exemption needed to start `WatchdogService` from a locked state. ([#519](https://github.com/thejaustin/ShizukuPlus/issues/519))
- **SU bridge redeploy now also triggers whenever the privileged service starts**, not only on app self-update — covers devices where the service wasn't running yet at update time (Xiaomi/HyperOS, Samsung One UI). Follow-up to [#423](https://github.com/thejaustin/ShizukuPlus/issues/423) (`9dba4bd3`).
- **Compat Hub install failures now show a specific reason** for insufficient storage, unsupported CPU architecture, and OEM install blocks (e.g. Samsung Auto Blocker) — unrecognized `pm install` errors now surface the actual failure token in the toast so users can self-diagnose without capturing logcat. Follow-up to [#412](https://github.com/thejaustin/ShizukuPlus/issues/412), [#446](https://github.com/thejaustin/ShizukuPlus/issues/446).
- **Update download failure notifications now distinguish cause** (insufficient storage, interrupted/unresumable transfer, network/HTTP error) instead of one generic "download failed" message. Follow-up to [#414](https://github.com/thejaustin/ShizukuPlus/issues/414).
- Fixed two dead in-app help links pointing at wiki pages that no longer exist (`wiki/Setup`, `wiki/Supported-apps`) — now point at real pages/sections.
- **Fixed the app icon's plus badge being almost entirely invisible on real devices** (confirmed via an on-device Samsung One UI notification-icon screenshot) — it was positioned to match the flat, non-adaptive uploaded image pixel-for-pixel, which sits outside the ~66dp/108dp circular safe zone real adaptive-icon mask/notification-icon compositors apply. A flat unmasked preview never caught this. Repositioned the plus to a spot verified against an actual circular-mask simulation; the cat/hexagon stay at their original scale and position.
- **Dev/Beta update channel could get stuck on a stale prerelease** — it always preferred the newest *prerelease*-flagged release over the newest release overall, even after a newer *stable* release had since been cut. Now compares actual version codes and takes whichever is genuinely newer. (Follow-up to the r2287-era Dev/Beta fix below — same function, a different edge case.)

### ✨ Enhancements

#### Server / Service (Root Compatibility)
- **SU Bridge now performs real framework operations instead of only mocking success**, with a graceful fallback to mocked success only when the real operation genuinely can't run at shell UID:
  - **`iptables --uid-owner` → real per-app network restriction.** Maps to `INetworkPolicyManager.setUidPolicy` (metered-background reject) *stacked with* the `cmd netpolicy` data-saver blacklist for a broader per-UID block, instead of pretending the kernel netfilter rule succeeded. ([`ed188594`](https://github.com/thejaustin/ShizukuPlus/commit/ed188594))
  - **Magisk `resetprop` → real `SystemProperties` set/read.** `resetprop <name> <value>` applies the property (visible in real `getprop`) and `resetprop <name>` returns the live value; deletes and read-only/SELinux-blocked props fall back to mocked success. ([`ed188594`](https://github.com/thejaustin/ShizukuPlus/commit/ed188594))
  - **`chmod`/`chown` attempt the real operation first.** Targets the server can actually modify (app data, `/data/local/tmp`, `/sdcard`) are changed for real; only privileged targets that need root fall back to mocked success so callers don't error out. ([`ed188594`](https://github.com/thejaustin/ShizukuPlus/commit/ed188594))
- **`toybox`/`toolbox` multiplexer calls are now unpacked like `busybox`** — applets invoked as `toybox mount …` / `toolbox iptables …` (the modern AOSP default) now hit the same interception hooks as when the applet is called directly, instead of bypassing them. Unlike busybox, no fake version string is emitted since these are the real system binaries.

#### Home Screen
- **Replaced fake one-handed offset with an authentic collapsing header** — the previous implementation pushed content down by 38% screen height using an artificial spacer with a decorative pill handle, which felt disconnected and broken: the blank gap had no visual relationship to the app bar, and the title never moved to center. Replaced with a proper Samsung One UI–style collapsing `Surface` header where the viewing area **is** the expanded app bar. The title now interpolates from center (expanded, 32/28sp ExtraBold) → start (collapsed, 20sp) using `BiasAlignment`, driven by a real `TopAppBarState` limit calculated from screen height. A hairline divider fades in at the bottom edge when fully collapsed. No fake spacers or pill handles.

#### Personalization — New Theme Controls
- **Standalone Bold Typography toggle** — enables the heavier font weights (38sp HeadlineLarge, 26sp TitleLarge, 17sp TitleMedium) from the One UI style independently, without requiring One UI's shape overrides or preference-theme changes. When both Bold Typography and One UI Style are on, One UI Style wins.
- **Standalone Expanded Headers toggle** — shows the collapsing `LargeTopAppBar` in settings screens without enabling the full One UI overlay. One UI Style still implies expanded headers; this toggle adds the layout to non-One-UI users.
- **Corner Rounding override** — fine-tune `ExtraLarge` corner sizes (cards, bottom sheets, dialogs) independently of the shape style: *Enhanced 32dp* (default, unchanged), *Gentle 20dp*, *Standard M3 28dp*, *Large 36dp*, *Maximum 44dp*, or *System Default* (base M3 tokens, no override). Applied as a final overlay so it wins over both the shape-style preset and One UI corners.
- **Follow System Animations** — when enabled, app animation durations scale to match the system's Developer Options animation speed (`ANIMATOR_DURATION_SCALE`) instead of the in-app Animation Intensity slider. Useful for users who prefer animations off at a system level.
- **Follow System Haptics** — when enabled, in-app haptic feedback respects the system-wide `HAPTIC_FEEDBACK_ENABLED` setting. If system haptics are disabled, app taps/gesture vibrations are silenced too.
- **One-Handed Mode decoupled from One UI Style** — the One-Handed Mode toggle no longer requires One UI to be active. It works as a standalone usability option (content shifted toward the bottom thumb zone) regardless of the active theme preset.
- **Custom Accent Color uses live selection as its summary** (`useSimpleSummaryProvider`) — shows the currently selected accent name instead of a static description string.

#### Settings & Navigation Restructuring
- **Renamed Feature Hub "Developer" section → "Experimental"** — the bottom category in Feature Hub is now labelled "Experimental" instead of "Developer", better reflecting that these features are unstable or high-risk rather than solely developer tools.
- **About moved into System category** — the "About" nav item is now the third entry in the System category (alongside Startup & Behavior and Advanced & Diagnostics), removing the standalone single-item About group that sat at the bottom of the main settings list.
- **Updates moved to Startup & Behavior, renamed "Updates"** — the auto-update, auto-install, update channel, manual check, and last-check-time preferences are now a single collapsible "Updates" section in Behavior settings. Renamed from "Auto Update" to "Updates" since it also contains the manual check and the release-channel toggle. The About screen now shows only version, source code, licenses, and developer options.
- **Dev/pre-release channel always accessible** — the update channel toggle (Stable / Dev / Pre-release) is no longer gated behind the auto-update toggle; users can switch channels whether or not auto-check is enabled.
- **Per-section corner style overrides** — "Shape & Icon Style" in Personalization now has two new options: *Home Card Corners* and *Settings Card Corners*, each with a SimpleMenu picker (Follow global setting / Sharp / Rounded / Large / Squircle / Extra Large). These override the global shape setting for just home screen cards or just collapsible settings section headers respectively. Applied at bind time in `HomeAdapter` and `CollapsiblePreferenceCategory`.
- **Fixed Feature Hub dropdown glitch (second fix pass)** — `updatePreferenceDependency()` previously set `isVisible` directly on preferences inside `CollapsiblePreferenceCategory`, which the category's `updateChildren()` would override on the next expand/collapse, causing hidden items to reappear. Visibility changes are now routed through the category's `setChildAvailable()`. Same fix applied to `clear_device_owner` in `ShizukuPlusSettingsFragment` and `nav_developer_options` in `AboutSettingsFragment`.
- **Settings condensed across all screens (M3E audit)** — Inspired by Material 3 Expressive design guidelines, thin 2-item sections have been merged to reduce scroll depth and category overhead:
  - Behavior settings: *Network* + *Activity & Status* merged into *Network & Activity* (4 items)
  - Advanced settings: *Help & Recovery* (2 items) absorbed into *Diagnostics* — help and bug report stay accessible without their own section header
  - App Management: *Swipe Gestures* + *Long Press Actions* merged into *Gestures & Actions* (7 items)
  - Personalization: *Motion* + *Display* merged into *Motion & Display* (5 items)
  - Feature Hub: Storage Bridge moved from a solo one-item *Storage & Files* section into *System & Performance*, removing the isolated wrapper
- **All settings category titles extracted to string resources** — every `CollapsiblePreferenceCategory` section title across all 9 settings screens now uses `@string/` references, making them fully translatable; hardcoded inline titles for categories are eliminated. Ukrainian translations added for all new keys.
- **Completed Ukrainian translation** — 145 ShizukuPlus-specific string keys were missing from the Ukrainian locale (Device Control, App Backup, Permission Manager, corner styles, help dialogs, Settings entries for AI/NPU, OverlayFS, DHizuku, SU Bridge, and more). Ukrainian is now at 100% coverage.
- **Completed Brazilian Portuguese translation** — 291 ShizukuPlus-specific string keys were missing from the Brazilian Portuguese locale. All keys are now covered, including doctor diagnostics, ADB dialogs, SU Bridge, Wireless ADB errors, and all new Settings categories. Thanks to [odorizzioficial](https://github.com/odorizzioficial) for the original pt-rBR contribution.

#### UI / UX
- **Material 3 Expressive (M3E) animation improvements** — home screen card entrances now use `m3_emphasized_decelerate` interpolator with a 0.92→1.0 scale-grow, matching the M3E motion spec. Spring press animations upgraded to `animateToFinalPosition()` with `STIFFNESS_MEDIUM + DAMPING_RATIO_NO_BOUNCY` for smooth mid-animation reversal. App Backup screen introduced as a new home card and detail screen.
- **Frosted glass AppBar** — when the Blur UI setting is enabled (Settings → Personalization → Frosted Glass Effect), the toolbar container's background is now semi-transparent on Android 12+, letting the window-level blur show through. Previously the opaque AppBar background blocked the blur entirely. ([#449](https://github.com/thejaustin/ShizukuPlus/issues/449))
- **M3E shape tokens updated** — `ShapeAppearance.Modern.Corner.ExtraLarge` cornerSize raised to 32dp (M3E ExtraLarge standard, up from 28dp).
- **Detail screens now use Z-axis (forward/back) transitions** instead of X-axis (lateral) — Z-axis (`MaterialSharedAxis.Z`) is the M3E standard for root→detail navigation. Subclasses can override `transitionAxis` to opt into X for truly lateral peer screens.
- **App icon plus badge repositioned** to match the intended design and separated back out into its own semi-transparent overlay layer (was previously baked into the flattened artwork at the wrong position).
- **Themed Icons (Material You) now scoped to just the plus badge** rather than the whole icon — the monochrome layer Android re-tints for Themed Icons no longer includes the cat/hexagon, since the platform re-tints the entire monochrome layer as one flat color and there's no way to theme only part of it.
- **New onboarding step**: "Themed app icon" toggle (defaults on) with a direct link to your launcher's icon-theming settings.
- **New wiki page: [Permissions](https://github.com/thejaustin/ShizukuPlus/wiki/Permissions)** — every permission Shizuku+ requests, mapped to the feature it powers and why.

#### Developer Experience
- **Release notes restyled** to Keep a Changelog's category vocabulary (Security → Breaking → Added → Fixed → Other), based on researching upstream Shizuku, the thedjchi sibling fork, and NewPipe's conventions.
- Added `.github/pull_request_template.md` and `CONTRIBUTING.md`.
- Repo description, topics, and homepage updated on GitHub for discoverability.

## [v13.6.0.r2287 → r2343]

### 🐛 Bug Fixes

#### Server / Service
- **Fixed `attachApplication` (binder code 17) falling into a dead branch of `Service.onTransact()`** — the call appeared to succeed to the connecting app, but the server never actually registered it as a client, so every API v13+ client's connection silently failed at the first step. The single largest root cause behind "Shizuku+ not detected" reports across this project's history. Affected Morphe, InstallerX Revived, Droid-ify, ObtainX, Obtainium, MT Manager, Termux `rish`, and others. (`8fbe5e47`, [#406](https://github.com/thejaustin/ShizukuPlus/issues/406))
- **Fixed the Watchdog's external crash-recovery mechanism (added for [#415](https://github.com/thejaustin/ShizukuPlus/issues/415)/[#417](https://github.com/thejaustin/ShizukuPlus/issues/417)) being silently inert** — `ShizukuStateMachine.update()` only preserved `STARTING`/`STOPPING`/`CRASHED` from the prior in-memory state when the binder was found dead; a prior `RUNNING` state fell through to `STOPPED` instead of `CRASHED`, so `WatchdogService`'s restart logic (which only reacts to `CRASHED`) never fired for an unexpected death — even with Watchdog enabled, even after the dedicated external `AlarmManager` re-arm added specifically to survive a full process freeze/kill. Also: a freshly cold-started process (exactly what that re-arm produces) had no in-memory record of the prior state at all, so even the "was it running" check was blind across a restart — fixed by persisting the last settled state. Found via live on-device verification, not a bug report.
- **Fixed apps authorized from Shizuku+'s own Application Management screen staying stuck showing "no access"** until manually force-stopped and relaunched — the server updated its own permission record and the OS-level runtime permission, but never told an already-connected client anything changed (there's no protocol-level way to push that correction to a live client). Fixed by force-stopping the app on a denied→granted transition, so its next launch gets a fresh handshake — mirroring the mechanism the revoke path already used for the identical reason. A second, related gap fixed the same way: only the specific process that triggered an interactive permission-request dialog got notified: any other already-connected process of the same app (e.g. a background `:service`) stayed stale. Found by directly comparing two screenshots from a reporter running an old vs. current build of the same third-party app ([#371](https://github.com/thejaustin/ShizukuPlus/issues/371)).
- Multiple rounds of Cached Apps Freezer (Android 12+) hardening: retry ladders extended to `{300, 1000, 3000, 9000}ms`, a post-startup catch-up pass for apps already running/frozen when the server (re)starts, and `IBinder.addFrozenStateChangeCallback` on API 36+ where available — see [#371](https://github.com/thejaustin/ShizukuPlus/issues/371) for the full investigation history.
- SU Bridge: fixed a redeploy leaving `rish_shizuku.dex` read-only from the previous run, breaking subsequent deploys with `EACCES`. ([#402](https://github.com/thejaustin/ShizukuPlus/issues/402))
- Shell (`rish`) consent: fixed the caller's UID not being threaded through when `callingPackage` is absent (classic `rish_shizuku.dex` doesn't include it), which made "Allow always" silently grant nothing. ([#391](https://github.com/thejaustin/ShizukuPlus/issues/391))

#### Manager App (UI)
- **Fixed the app icon diverging from upstream RikkaApps/Shizuku's cat/hexagon artwork** beyond the intentional plus badge (size, position, and background/foreground layer split had all drifted) — reverted to upstream's unmodified art with just the plus repositioned over it.
- **Fixed the "Network monitor" notification running permanently for every user** — `AutomationService` was started unconditionally on every app launch, producing a permanent foreground notification and a 2-second background polling loop for a feature that was never functional: its only two rules (`NetworkFirewallRule`, `AppSpecificProfileRule`) matched hardcoded demo values (`"HomeWiFi"`/`"WorkNetwork"` SSIDs, `"com.banking.app"`/`"com.games.app"` packages) that can never match a real device, with all real logic commented out. Stopped the service from auto-starting; the scaffolding remains in place pending real rule implementation (#6).
- **Fixed the "Start on boot" toggle silently reporting "off" while boot auto-start was actually enabled and running regardless** — it read `getComponentEnabledSetting()`, which returns "default" (not "enabled") for anyone who never explicitly touched the toggle, even though the receiver's manifest declares it enabled by default.
- Fixed the Auto Blocker "Check" action routing to a raw system intent instead of the correct Samsung settings deep link.
- Restored the responsive 2-column home grid on large screens/DeX. ([#76](https://github.com/thejaustin/ShizukuPlus/issues/76))
- Fixed deprecated `ListPreference` summary warnings across 10+ settings screens; extracted 100+ hardcoded English strings for i18n; added TalkBack support for swipe-to-act gestures in Application Management.

### ✨ Enhancements

#### Theming
- **New "Cut (Angular)" shape style** — a real octagon silhouette (cut corners), not just another rounded-corner radius variant.
- **One UI Style toggle rescoped to structure only** (shapes/typography) — color is the dynamic-color/custom-accent toggle's job; removed the color overrides that previously competed with it.

#### Locale
- **Migrated locale handling to `AppCompatDelegate.setApplicationLocales()`** (Android 13+ per-app language API), replacing the legacy custom mechanism — integrates with the system Settings → App Info → Language screen. ([#429](https://github.com/thejaustin/ShizukuPlus/issues/429))

#### Developer Experience
- **Fixed release notes silently generating empty Added/Fixed/Other sections on every release** since the Keep a Changelog restyle above — a `grep -vFf` against an empty exclude pattern matches every line, so the categorization step excluded everything whenever a release had no security/breaking commits (the common case). Verified against GitHub's actual published bodies for several recent releases before fixing; republished corrected notes for the affected releases and backfilled the historical rollup.
- **Fixed a manual `workflow_dispatch` run against a non-master branch being able to publish a real, non-prerelease "Latest" release** — the `prerelease` input defaults to `false`, which is the intentional stable-promotion mechanism for master, but nothing stopped that default from applying to any other branch too.
- Updated the release-notes "most recent major"/"most recent critical fix" spotlight pointers, stale since r2202/r2153.

## [v13.6.0.r2287]

### 🐛 Bug Fixes

#### Manager App (UI)
- **Fixed a launch crash on some OEM builds** (observed on Samsung OneUI 3.1/Android 11): notification icons that used a theme-attribute tint (`android:tint="?attr/..."`) could fail to render in the system's own theme context, throwing `RemoteServiceException: Couldn't create icon StatusBarIcon` and crashing the app outright. Found and fixed 4 affected icons (`AutomationService`'s foreground notification plus 3 others reused across update/wireless-ADB notifications). Added `scripts/dev/check-notification-icons.sh` (wired into `scripts/dev/lint.sh`) and a JUnit regression test so this class of bug can't silently reappear. ([#422](https://github.com/thejaustin/ShizukuPlus/issues/422))
- **Fixed Update channel: Dev/Beta channel silently tracking the same release as Stable.** This is a regression of the earlier r2248-era fix below — `checkViaApi()` picked the newest release *by creation date* instead of by its `prerelease` flag, so once a stable release was cut, the dev/beta channel converged on it too. Also fixed the underlying CI bug: `gh release create` computed `IS_PRERELEASE` for the build flavor but never passed `--prerelease` to the release itself, so every published release was `prerelease: false` regardless of channel. ([#407](https://github.com/thejaustin/ShizukuPlus/issues/407))
- **SU Bridge self-test now shows the actual deploy failure reason** (exit code/stderr) instead of a generic "could not deploy" message — the detail was already being captured to logcat but never reached the dialog users actually see/report. ([#402](https://github.com/thejaustin/ShizukuPlus/issues/402))

## [Unreleased / Build r2248+]

### 🐛 Bug Fixes

#### Server / Service
- Fixed `attachApplication` (binder code 17) dead-code regression that caused ALL API v13+ clients to fail. Affected: Morphe, InstallerX Revived, Droid-ify, ObtainX, Obtainium, MT Manager APK install, Termux `rish`. ([#406](https://github.com/thejaustin/ShizukuPlus/issues/406), [#394](https://github.com/thejaustin/ShizukuPlus/issues/394), [#392](https://github.com/thejaustin/ShizukuPlus/issues/392), [#391](https://github.com/thejaustin/ShizukuPlus/issues/391), [#387](https://github.com/thejaustin/ShizukuPlus/issues/387), [#386](https://github.com/thejaustin/ShizukuPlus/issues/386))
- Fixed shell consent (`rish`/`adb`) not persisting after `Allow always` tap. Callers are now identified by UID via `Os.getuid()` fallback even when PM lookup fails. ([#391](https://github.com/thejaustin/ShizukuPlus/issues/391), [#398](https://github.com/thejaustin/ShizukuPlus/issues/398))
- Fixed SU bridge self-test failing due to writing to an already-open file descriptor. ([#402](https://github.com/thejaustin/ShizukuPlus/issues/402))
- Fixed Live Activity notification reappearing after disabling the toggle. ([#400](https://github.com/thejaustin/ShizukuPlus/issues/400))
- SU bridge: removed the `id()`/`whoami()` shell function mocks from the dynamic Magisk-mode injection header — they were shadowing the real coreutils binaries for every `sh -c` call routed through the bridge, not just root-check probes.
- Fixed `newProcess()` dropping the entire boot environment (`BOOTCLASSPATH`, `ANDROID_DATA`, `ANDROID_ROOT`, etc.) when Magisk mocking is enabled and the caller passes a `null` env — it now seeds from `System.getenv()` before appending the Magisk vars, instead of replacing the env outright. Fixes spawned `app_process` children dying instantly with `ANDROID_DATA environment variable unset`. ([#410](https://github.com/thejaustin/ShizukuPlus/issues/410))

#### Manager App (UI)
- **Eliminated black screen flash** on every theme/accent/icon/blur change — settings screen now recomposes in-place without `Activity.recreate()`. ([#407](https://github.com/thejaustin/ShizukuPlus/issues/407) adjacent)
- Fixed Update channel: Dev/Beta channel now correctly fetches pre-releases and selects the right APK (Plus vs Drop-In). ([#407](https://github.com/thejaustin/ShizukuPlus/issues/407))
- Fixed bottom navigation bar overlapping: Feature Hub, Settings list, Activity Log, and App search bar. 
- Fixed Dhizuku Mode toggle not persisting state immediately on change.
- **Fixed "Shizuku is running" status icon** rendering as a garbled server-rack-and-checkmark mashup — reverted to the clean circle-checkmark glyph.
- **Fixed One-handed mode squeezing all content into the bottom-right corner** — the scale-down pivot was anchored at the corner instead of bottom-center, the actual Samsung OneUI behavior. Affected both Home and Settings.
- **Fixed update downloads appearing to hang instead of prompting to install** — the silent-install attempt (via root/Shizuku) had no timeout, so a stuck root prompt or dead Shizuku binder wedged the coroutine forever with no fallback to the system installer. Now falls back after 5s.
- Fixed update download progress notification vibrating/alerting on every 500ms progress tick instead of only once.
- **Manual crash reports were shipping with empty log sections** (`[#405](https://github.com/thejaustin/ShizukuPlus/issues/405)`, `[#397](https://github.com/thejaustin/ShizukuPlus/issues/397)`, `[#317](https://github.com/thejaustin/ShizukuPlus/issues/317)`) — the logcat tail filter (`*:S AndroidRuntime:E ...`) silenced everything by default and only allow-listed tags that didn't match real crash output. Now captures the last 300 unfiltered lines of the app's own logcat.
- Fixed `showStartAdbHome()` defaulting to `true` in Java while its XML preference (`show_start_adb_home`) defaults to `false` — first-run users saw the "Start ADB" home shortcut despite the setting screen showing it off.

### ✨ Enhancements

#### UI / UX  
- **Redesigned App Icon**: Added a "Plus" badge in the upper right of the app icon across the board. The Plus integrates directly into the original hexagon geometry.
- **Themed Icon Support**: Implemented a fully vector Material You monochrome icon, enabling the app icon (including the new Plus badge) to respond flawlessly to expressive theme color changes.
- **Authentic Samsung OneUI one-handed mode**: Content scales to 75% with bottom-center pivot anchor (matching Samsung's actual behavior) with smooth spring animation. Works on all devices.
- **Samsung OneUI Settings header**: LargeTopAppBar uses ExtraBold (W800) title at 28sp with −0.5sp letter-spacing and transparent container — matching OneUI 6/7 Settings exactly.
- **App search bar**: Modernized with Material 3 pill shape (28dp corner radius).
- Shell consent notification now shows the app package name instead of "cannot be identified" when PM lookup fails.

## [v13.6.0.r2239]

### 🐛 Bug Fixes

#### Server / Service
- **Power-save whitelist re-applied on each `bindApplication` retry** — clients on aggressive battery saver OEMs were losing their server connection because the whitelist exemption was granted only at startup, not on each rebind; now re-applied every time a client reconnects.
- **Binder delivery retried on frozen-app failure with actionable UI feedback** — when a Cached Apps Freezer (Android 12+) thaw takes too long, the retry now shows a dialog explaining why the connection is slow instead of silently failing. (`ad92224b`)
- **Watchdog scope clarified; RNDIS/Ethernet transport monitored** — the Wi-Fi connectivity check now also watches USB tethering and Ethernet interfaces, so Watchdog auto-reconnect fires over USB ADB, not only over Wi-Fi. (`e2207af1`)
- **Fixed `newProcess()` dropping the entire boot environment when Magisk mocking is enabled** — `BOOTCLASSPATH`, `ANDROID_DATA`, `ANDROID_ROOT`, etc. were stripped from the child process env when the caller passed `null`, causing spawned `app_process` children to die instantly with `ANDROID_DATA environment variable unset`. ([#410](https://github.com/thejaustin/ShizukuPlus/issues/410))

## [v13.6.0.r2222]

### 🐛 Bug Fixes

#### Server / Service
- **Shell caller now correctly identified by UID fallback** — when `callingPackage` is absent (as in classic `rish_shizuku.dex`), the caller's UID is resolved via `Os.getuid()` so "Allow always" grants persist correctly. ([#391](https://github.com/thejaustin/ShizukuPlus/issues/391))
- **Package name shown in shell consent notification** — consent prompt now shows the app's display name instead of "cannot be identified" when the PM lookup succeeds, and falls back to the package name (not a blank) when it does not. ([#398](https://github.com/thejaustin/ShizukuPlus/issues/398))
- **Shell consent skipped when caller is already authorized** — consent notification no longer fires for apps that already have permanent permission. (`b035b101`)
- **App display name shown in consent dialog** — replaced raw package ID with the user-visible app label. (`dd77e934`, [#398](https://github.com/thejaustin/ShizukuPlus/issues/398))
- **Shell consent notification: Allow/Deny action buttons added** — users can now grant or deny directly from the notification shade without launching the dialog. (`bd7898de`)
- **Shell consent events logged to Activity Log** — every consent grant/deny from rish or ADB is recorded so users can audit shell access history. (`407656e2`)
- **Allow rish for apps without Shizuku permission in manifest** — apps that call `rish` without pre-declaring the Shizuku permission in their manifest now get a consent prompt instead of an unconditional denial. ([#387](https://github.com/thejaustin/ShizukuPlus/issues/387))

#### Manager App (UI)
- **Installer NPE cluster fixed** — three null-dereference crashes in the compat hub / APK installer path resolved; dialog height is now responsive on small screens. (`82ab63b5`)
- **Plain-text backup export added** — backup data can now be exported without encryption for manual inspection/migration. (`f89c4beb`)
- **OS permissions re-granted for pre-July-19 authorized apps on server start** — apps authorized before the permission-grant overhaul received no OS runtime permission on their next connect; a startup catch-up pass now closes this gap. (`f89c4beb`)

## [v13.6.0 / r2215]

*Initial public release of Shizuku+*

### ✨ Added

- **Shizuku+ core**: full fork of thedjchi/Shizuku with package `af.shizuku.manager` / `af.shizuku.plus.api` (coexists alongside stock Shizuku)
- **Material 3 Expressive theme** — `Theme.Material3Expressive` across all screens
- **Modular home screen** with drag-and-drop reorderable cards (`HomeViewModel` + Mavericks MVI)
- **Root Compatibility Hub** — dashboard for 60+ root apps; auto-configures them to use the SU Bridge
- **Wireless ADB pairing** (mDNS discovery) with QR code, PIN, and manual entry modes
- **Scripting** — save and run privileged shell snippets; auto-run on Shizuku service start
- **Activity Log, rebuilt** — Timeline, search, filters, export and real app names.
- **Update channel** — in-app stable and dev/beta APK download and install
- **Service Doctor** — step-by-step diagnostic tool for common Shizuku startup failures
- **Sentry crash reporting** (manually initialized; `io.sentry.auto-init=false`)
- **Dhizuku device-owner mode** support
- **PixelCopy + decorView overlay** to eliminate the black-screen flash on theme changes (`185b24c0`)
