# Credits

Shizuku+ stands on a lot of other people's work. This page lists the projects it builds on, the libraries inside it, and everyone who has sent code, translations, bug reports or testing time. Missing, or listed wrong? Open an issue and I'll fix it.

[Projects](#upstream--sister-projects) · [Libraries](#open-source-libraries) · [Contributors](#contributors) · [Thank-yous](#acknowledgments)

Shizuku+ is a community-driven enhancement and fork of [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku), which is itself a fork of the original [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku). This project is not affiliated with the original RikkaApps team.

Thanks to the following upstream contributors and projects whose work makes Shizuku+ possible:

- **[RikkaApps / Rikka](https://github.com/RikkaApps)** — For the foundational Shizuku project and its elegant API design.
- **[thedjchi](https://github.com/thedjchi)** — For the intermediate fork and quality-of-life improvements, and for carrying the **Android 17 (SDK 37) compatibility** work that Shizuku+'s A17 support is adapted from.
- **[kerneldroid / Nightzuku](https://github.com/kerneldroid/Nightzuku)** — Origin of the Android 17 hidden-API `deviceId` compatibility approach (the `Android17Compat` / `InstalledPackagesCompat` reflection layer) and Local Network Protection handling that this fork's A17 support descends from.
- **[rushiranpise / Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next)** — For high-reliability fork improvements: watchdog auto-recovery, persistent TCP handling, Google TV remote pairing optimization, and APK observer re-arming across manager updates.
- **[HmnDev-Tech / Shevery](https://github.com/HmnDev-Tech/shevery)** — For inspiring modern Jetpack Compose M3 Expressive layouts, side-by-side namespace isolation concepts, biometric authorization gates, and modular extensions, and for documenting the ADB module format our script modules follow.
- **[roro2239 / Stellar](https://github.com/roro2239/Stellar)** — For architectural concepts in multi-dimensional granular permissions and companion lifecycle startup bindings.
- **[LandonMoran](https://github.com/LandonMoran)** — For porting Nightzuku's Android 17 support into the thedjchi fork and **verifying it end-to-end on a physical Android 17 device** (pairing, service start, and the authorized-apps list), which is the field validation Shizuku+'s port builds on.
- **[Muntashir Akon](https://github.com/MuntashirAkon)** & **[DP-Hridayan](https://github.com/DP-Hridayan)** — For the aShell You codebase, which inspired the terminal, snippet, and shell automation features.
- **[iamr0s](https://github.com/iamr0s)** — For Dhizuku, enabling the unified Device Owner privilege mode, and AndroidAppProcess for standalone Java process execution.
- **[pascua28](https://github.com/pascua28)** — For native Samsung System UID 1000 escalation integration.
- **[ShizukuExt-SystemUID](https://github.com/ShizukuExt)** — For conceptualizing systemic UID 1000 privilege escalation beyond standard limits.
- **[XiaoTong6666 / Sui](https://github.com/XiaoTong6666/Sui)** & **[RikkaApps / Sui](https://github.com/RikkaApps/Sui)** — For system-level superuser interface architecture and root bridging concepts.
- **[MorpheApp / Morphe Manager](https://github.com/MorpheApp/morphe-manager)** — For the timeline changelog that inspired our release notes and Activity log, and for the way add-ons load from repositories. No code reused.
- **[sameerasw / Essentials](https://github.com/sameerasw/essentials)** — For short, grouped update notes, which inspired the topics in our release notes. No code reused.
- **[CloudStream](https://github.com/recloudstream/cloudstream)** & **[Grayjay](https://github.com/futo-org/grayjay-android)** — For the plugin repository ideas behind Modules & Plugins. No code reused.
- **[timschneeb / awesome-shizuku](https://github.com/timschneeb/awesome-shizuku)** — For ecosystem cataloging and curation of Shizuku-compatible applications.

## Upstream & Sister Projects

| Project | Role |
| --------- | ------ |
| [Shizuku](https://github.com/RikkaApps/Shizuku)<br>by RikkaApps / Rikka<br>Apache 2.0 | Foundational privileged-process architecture |
| [Shizuku (fork)](https://github.com/thedjchi/Shizuku)<br>by thedjchi<br>Apache 2.0 | Intermediate fork with QoL improvements; carried the Android 17 compat work Shizuku+ adapted |
| [Nightzuku](https://github.com/kerneldroid/Nightzuku)<br>by kerneldroid<br>Apache 2.0 | Origin of the Android 17 hidden-API `deviceId` + Local Network Protection compatibility approach |
| [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next)<br>by rushiranpise<br>Apache 2.0 | High-reliability fork: watchdog auto-recovery, TCP persistence, and APK re-arm updates |
| [ShizukuTendCF](https://github.com/frdminc/ShizukuTendCF)<br>by djbclark (Freedom Included)<br>Apache 2.0 | Security hardening of the server, installs and restores; managed Drop-In work (being merged, #722); CI hardening for release signing |
| [Shevery](https://github.com/HmnDev-Tech/shevery)<br>by HmnDev-Tech<br>Apache 2.0 | Modernized Compose UI, biometric gates, and modular extensibility inspiration |
| [Stellar](https://github.com/roro2239/Stellar)<br>by roro2239<br>MPL-2.0 | Granular multi-dimensional permission system and lifecycle bindings inspiration |
| [Shizuku (fork)](https://github.com/pascua28/Shizuku)<br>by pascua28<br>Apache 2.0 | Samsung UID 1000 system execution exploit |
| [ShizukuExt-SystemUID](https://github.com/ShizukuExt)<br>by ShizukuExt Team<br>Apache 2.0 | System UID privilege escalation concepts |
| [Dhizuku](https://github.com/iamr0s/Dhizuku)<br>by iamr0s<br>GPL-3.0 | Device Owner binder sharing idea behind Dhizuku Mode |
| [Dhizuku-API](https://github.com/iamr0s/Dhizuku-API)<br>by iamr0s<br>MIT | Interface files that let Dhizuku apps talk to Shizuku+ |
| [AndroidAppProcess](https://github.com/iamr0s/AndroidAppProcess)<br>by iamr0s<br>LGPL-3.0 | Standalone high-privileged Java process wrapper |
| [aShell You](https://github.com/DP-Hridayan/aShellYou)<br>by DP-Hridayan / Muntashir Akon<br>GPL-3.0 | Privileged shell execution and script snippet terminal inspiration |
| [Sui](https://github.com/XiaoTong6666/Sui)<br>by XiaoTong6666 / RikkaApps<br>GPL-3.0 | Superuser interface architecture and root bridge concepts |
| [Morphe Manager](https://github.com/MorpheApp/morphe-manager)<br>by MorpheApp<br>GPL-3.0 | Timeline changelog and add-on repository inspiration, no code reused |
| [Essentials](https://github.com/sameerasw/essentials)<br>by sameerasw<br>MIT | Grouped update notes inspiration, no code reused |
| [awesome-shizuku](https://github.com/timschneeb/awesome-shizuku)<br>by timschneeb<br>CC-BY-SA 3.0 | Community directory of Shizuku apps; tells us which apps to add to the built-in app list (descriptions are not copied from it) |
| [shizuku-modules](https://github.com/rushiranpise/shizuku-modules)<br>by rushiranpise<br>No licence stated | Index of Shizuku projects, used to find apps for the built-in app list |

## Open Source Libraries

<details>
<summary><b>Show all libraries</b></summary>
<br>

| Library | License |
| --------- | --------- |
| [AndroidX Jetpack](https://developer.android.com/jetpack)<br>by Google / AOSP | Apache 2.0 |
| [Material Components](https://github.com/material-components/material-components-android)<br>by Google | Apache 2.0 |
| [Material Symbols](https://fonts.google.com/icons)<br>by Google | Apache 2.0 |
| [Kotlin / Coroutines / Serialization](https://github.com/JetBrains/kotlin)<br>by JetBrains | Apache 2.0 |
| [RikkaX Libraries](https://github.com/RikkaApps) (appcompat, material, insets, html, recyclerview, preference, lifecycle, parcelablelist)<br>by Rikka | Apache 2.0 |
| [Hidden API / Refine](https://github.com/RikkaApps/HiddenApiRefinePlugin)<br>by Rikka | MIT (Refine) |
| [Mavericks (MvRx)](https://github.com/airbnb/mavericks)<br>by Airbnb | Apache 2.0 |
| [Lottie](https://github.com/airbnb/lottie-android)<br>by Airbnb | Apache 2.0 |
| [Coil](https://github.com/coil-kt/coil)<br>by Coil Contributors | Apache 2.0 |
| [Koin](https://github.com/InsertKoinIO/koin)<br>by Koin Contributors | Apache 2.0 |
| [Timber](https://github.com/JakeWharton/timber)<br>by Jake Wharton | Apache 2.0 |
| [libsu](https://github.com/topjohnwu/libsu)<br>by topjohnwu | Apache 2.0 |
| [AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass)<br>by LSPosed | Apache 2.0 |
| [libcxx](https://github.com/lsposed/libcxx)<br>by LSPosed / LLVM | Apache 2.0 + LLVM Exception |
| [AppIconLoader](https://github.com/zhanghai/AppIconLoader)<br>by Zhang Hai | Apache 2.0 |
| [BoringSSL (NDK)](https://github.com/vvb2060/BoringSSL_Android)<br>by vvb2060 / Google | Apache 2.0 / ISC |
| [Gson](https://github.com/google/gson)<br>by Google | Apache 2.0 |
| [LeakCanary](https://github.com/square/leakcanary)<br>by Square | Apache 2.0 |
| [AboutLibraries](https://github.com/mikepenz/AboutLibraries)<br>by Mike Penz | Apache 2.0 |
| [Bouncy Castle](https://www.bouncycastle.org/)<br>by Legion of Bouncy Castle | MIT |
| [Sentry Android SDK](https://github.com/getsentry/sentry-java)<br>by Sentry | MIT |
| [SQLite (C Recovery API / CLI)](https://sqlite.org/)<br>by D. Richard Hipp / SQLite Consortium | Public Domain |

</details>

Full license texts and per-library details: [OPEN_SOURCE_LICENSES.md](OPEN_SOURCE_LICENSES.md) | [NOTICE](NOTICE)

## Contributors

### Code

| Contributor | Contribution |
|-------------|--------------|
| [thejaustin](https://github.com/thejaustin) | Project founder & primary maintainer — all core Plus features, UI/UX, and infrastructure |
| [thedjchi](https://github.com/thedjchi) | Intermediate fork base; Android 17 (SDK 37) compatibility groundwork |
| [Kevin Doremy](https://github.com/KevinDoremy) | Dead code removal, unused import cleanup, layout & class refactoring |
| [Ryfter](https://github.com/Ryfter) | mDNS timeout improvements, FGS subtype refactoring, notification UX |
| [vvb2060](https://github.com/vvb2060) | AGP build system updates, LTO optimization, license clarifications |
| [Haruue Icymoon](https://github.com/haruue) | Documentation & README improvements |
| [djbclark](https://github.com/djbclark) | Server security: permission scopes checked on every call, safer installs, restores and updates (#739–#746); saved permissions that survive a restart (#594, #595); one "Allow USB debugging" prompt per start (#592); Android 17 user list and local-network consent (#731, #734); ADB key pinning groundwork (#783); stock-API fixes and the fork-migration guide (#572–#582) |
| [Enursha](https://github.com/Enursha) | BinderContainer keep-rules and binder delivery to stock clients; manager "not running" status fix (#307, #308) |
| [udmodz0](https://github.com/udmodz0) | Ecosystem tooling, repository automation, and awesome-shizuku curation; bottom navigation clearance fix (#644) |
| [Beatrice-betty](https://github.com/Beatrice-betty) | Legacy `rish` support for clients such as MT Manager; Chinese translation completion (#612) |
| [annadostoevskaya](https://github.com/annadostoevskaya) | Streamed AI Core+ window-hierarchy dumps for large screens, with bounds, package and editable attributes (#759) |
| [MusiCode1](https://github.com/MusiCode1) | ADB proxy exit codes, readable light theme, AI Core+ bridge reconnect (#774, #775, #776) |
| [mcytd-trumpet](https://github.com/mcytd-trumpet) | Uptime format, readable settings header, Home edit mode leak fix (#738); Chinese translation (#737, #781, #788) |
| [Y8765](https://github.com/Y8765) | App list entry for ShizuShot (#790) |

### Translations

| Language | Contributor |
|----------|-------------|
| Azerbaijani | [Figim](https://github.com/Figim) |
| Brazilian Portuguese | [odorizzioficial](https://github.com/odorizzioficial), [ViictorNunes](https://github.com/ViictorNunes), [Gabriel Loko](https://github.com/gabriellokoh) (Crowdin corrections) |
| Simplified Chinese | [Yizutt](https://github.com/Yizutt), [JeffioZ](https://github.com/JeffioZ), [qianyumeng0228](https://github.com/qianyumeng0228), [Beatrice-betty](https://github.com/Beatrice-betty), [YW-noob](https://github.com/YW-noob) (AI-assisted, reviewed by a native speaker), [mcytd-trumpet](https://github.com/mcytd-trumpet) |
| Ukrainian | [insabon](https://github.com/insabon), [AmakerGame](https://github.com/AmakerGame) |
| Korean | [lightcorejs777](https://github.com/lightcorejs777) |
| Traditional Chinese | [Yizutt](https://github.com/Yizutt) (AI-assisted) |
| Hebrew | [MusiCode1](https://github.com/MusiCode1) (AI-assisted) |
| Urdu | [hamzaharoon1314](https://github.com/hamzaharoon1314) |
| French | [Ryfter](https://github.com/Ryfter), [T. Clement](https://github.com/thibaultclement) |
| Vietnamese | [ThePrimalPea](https://github.com/ThePrimalPea) |
| Filipino | [IverCoder](https://github.com/IverCoder) |
| Italian | [Dany-coder778](https://github.com/Dany-coder778) |
| Japanese | [MES-mitutti](https://github.com/MES-mitutti) |

*Plus many more via community translation through [Crowdin](https://crowdin.com/project/ShizukuPlus) — thank you to all translators!*

> **Machine-assisted drafts:** where a language was still incomplete, missing strings were filled with AI-assisted drafts in `strings_machine_translated.xml` and are **flagged for native review**. Translations from Crowdin come back as automatic sync pull requests, and once Crowdin has a translator's version of a string, its draft is dropped. If you speak the language, corrections are very welcome — see [TRANSLATING.md](TRANSLATING.md).

## Acknowledgments
- Special thanks to **AkayamiShurui42** for the proactive security research and stability patches (Reference: #239).
- Thank you to **AlexeiCrystal** for identifying MIUI crash bugs and suggesting the Compat Hub workaround for legacy apps (#241, #242).
- Thank you to **ddnexus** and **kai-bash** for highlighting the Device Owner factory reset trap and Google Backup conflicts (#237).
- Thank you to **Kevinco1** for feedback on root compat app detection issues (#243).
- Thank you to **aragortsantiago6-beep** and **Scoop2389** (Pixel 9a) and **ConversionRituals** (Xiaomi) for on-device Android 16/17 testing, crash reports, and logs that drove the SDK 37 hidden-API and Local Network Protection compatibility fixes (#317, #323).
- Thank you to **gmm96** for extensive multi-round logcat debugging across several builds that pinned down the Cached Apps Freezer binder-delivery bug (#371).
- Thank you to **bilemke** for isolating the stock-API regression that led to removing the legacy binder proxy (#584), and to everyone who filed crash reports and tested builds recently.
- Thank you to **[odorizzioficial](https://github.com/odorizzioficial)** for the complete Brazilian Portuguese translation (#409), and for the detailed report on the Samsung "Sleeping apps" Watchdog freeze (#415).
- Thank you to **[deathgamer29016](https://github.com/deathgamer29016)** for isolating the Samsung One UI 8 / Android 16 Dhizuku mode authorization regression (#670).
- Thank you to **[alexyao2015](https://github.com/alexyao2015)** for reporting the Wireless ADB custom port persistence issue on Pixel 9 running Android 17 (#668).
- Thank you to **[NickShlyft05](https://github.com/NickShlyft05)** for providing manual crash logs and hardware reproduction on Motorola Moto G Power running Android 16 (#649).
- Thank you to **[0xlne](https://github.com/0xlne)** for architectural insights on package name randomization and enterprise profile stealth detection (#469).
- Thank you to **[starboyopunole](https://github.com/starboyopunole)** for Awesome-Shizuku community coordination and ecosystem tool integration.
- Thank you to the people who sent in the most bug reports and ideas: [tomekkowal197](https://github.com/tomekkowal197), [BuddhaDiedLaughing](https://github.com/BuddhaDiedLaughing), [AlexeiCrystal](https://github.com/AlexeiCrystal), [rienfromtheindex](https://github.com/rienfromtheindex), [rvncore](https://github.com/rvncore), [GreenMystic](https://github.com/GreenMystic), [adityamall3181](https://github.com/adityamall3181), [Bryancyriel7](https://github.com/Bryancyriel7), [pquantin](https://github.com/pquantin), [yiyoh255-ctrl](https://github.com/yiyoh255-ctrl), [Golphin0](https://github.com/Golphin0), [Freddyto25](https://github.com/Freddyto25) and [millerb0212](https://github.com/millerb0212).
- Thank you to [FKXshadow](https://github.com/FKXshadow) for patient, repeated testing of the navigation bar and Apps page (#700, #787).
