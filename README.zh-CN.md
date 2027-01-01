<div align="center">

# Shizuku+

**无需 root，让你信任的应用在 Android 上做到更多。**

<p align="center">
<a href="https://github.com/thejaustin/ShizukuPlus/stargazers"><img src="https://img.shields.io/github/stars/thejaustin/ShizukuPlus?style=flat-square&amp;label=Stars&amp;color=7d7519&amp;labelColor=5c5612" alt="Stars"></a>
<a href="https://github.com/thejaustin/ShizukuPlus/releases"><img src="https://img.shields.io/badge/dynamic/regex?url=https%3A%2F%2Fraw.githubusercontent.com%2Fthejaustin%2Fthejaustin%2FHEAD%2FREADME.md&amp;search=DL%3AShizukuPlus%20--%3E%28%5Cd%2B%29%28%3F%3A%5C.%5Cd%2B%29%3F%28%5Ba-zA-Z%5D%2A%29&amp;replace=%241%242&amp;style=flat-square&amp;label=Downloads&amp;color=a85f1c&amp;labelColor=805020" alt="Downloads"></a>
<a href="https://github.com/thejaustin/ShizukuPlus/releases/latest"><img src="https://img.shields.io/github/v/release/thejaustin/ShizukuPlus?style=flat-square&amp;label=Stable&amp;color=2e8b57&amp;labelColor=1f5f3b" alt="Stable release"></a>
</p>

[下载](#下载) · [快速开始](#快速开始) · [功能](#增加了什么) · [帮助](#帮助) · [开发者](#开发者指南)

[English](README.md) · **简体中文** · [参与翻译](https://crowdin.com/project/ShizukuPlus)

</div>

> **中文翻译说明**：简体中文（`zh-rCN`）本地化由 [Yizutt](https://github.com/Yizutt) 维护。如发现译文问题，或希望参与中文翻译，请到 **[下游仓库 Yizutt/ShizukuPlus](https://github.com/Yizutt/ShizukuPlus)** 提交 issue 或 pull request —— 我们会**每日定时检查反馈与提交**。详见下方「简体中文（zh-rCN）本地化」。

## 这是什么？

有些应用需要的权限比 Android 平时给的更多，例如冻结预装应用、静默安装、修改隐藏设置。常见的办法是 root，而 [Shizuku](https://github.com/RikkaApps/Shizuku) 是另一种办法。

从技术上说，它运行一个与 ADB 权限相同的小型服务（如果设备已 root，则可使用 root 权限），让你批准的应用通过它调用 Android 系统 API。可以把它理解为在电脑上“以管理员身份运行”程序，只不过由你决定哪些应用能获得这种权限，并且随时可以收回。

**Shizuku+ 是我的 fork**，基于 [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku)。它支持同样的应用，并加入了我自己一直想要的功能。这是一个业余项目，有些地方还不够完善；哪些能用、哪些还不行，见[功能状态](docs/feature-status.md)（英文）。

## 增加了什么

- **服务医生**：找出服务无法启动或经常停止的原因，并提供修复方法。
- **看门狗**：服务停止后重新启动它，即使手机让整个应用进入休眠。
- **按应用限制权限**：例如允许某个应用管理软件包，但不允许它执行 shell 命令。风险最高的权限默认关闭。
- **Dhizuku 模式**：无需电脑或 root，即可使用为 Dhizuku 开发的应用，如 Hail 和 OwnDroid。开启期间 Android 会限制安全文件夹等功能，请先阅读下方的[帮助](#帮助)。
- **支持部分 root 应用**：一些需要 root 的应用可以改用 Shizuku+，但并非所有操作都能实现。
- **应用工具**：备份、恢复和冻结应用，或一次修改多个应用的权限。
- **外观**：AMOLED 纯黑、One UI 风格，以及可以重新排列的悬浮导航栏。

这些功能都可以关闭。详情见[完整功能列表](docs/features.md)（英文）。

## 下载

**[从 GitHub Releases 下载 Shizuku+](https://github.com/thejaustin/ShizukuPlus/releases)**，选择名为 `Shizuku+-<version>.apk` 的文件。它可以与原版 Shizuku 同时安装。

[![Newest build](https://img.shields.io/github/v/release/thejaustin/ShizukuPlus?include_prereleases&sort=date&style=flat-square&label=Newest%20build&color=3060bf&labelColor=204080)](https://github.com/thejaustin/ShizukuPlus/releases)

新版本会先以预发布版（Pre-release）推出，之后才是稳定版。想要更稳妥，请下载[最新稳定版](https://github.com/thejaustin/ShizukuPlus/releases/latest)。

<details>
<summary><b>其他文件是做什么的？</b></summary>
<br>

- `Shizuku+-Drop-In-<version>.apk`\
  想替换原版 Shizuku。它使用原版包名（`moe.shizuku.privileged.api`），不能与原版同时安装。
- `Shizuku+-Compat-Hub-<version>.apk`\
  某个应用找不到主应用。也可以在 Shizuku+ 内安装。使用 Drop-In 时不需要。
- `Shizuku+-Dhizuku-Compat-<version>.apk`\
  在 Dhizuku 模式下使用基于旧版 Dhizuku 库的应用（如 Amarok 0.10.1）。不能与真正的 Dhizuku 同时安装。

</details>

## 快速开始

需要 **Android 7 或更高版本**，最高支持 Android 17。

| 启动方式 | 适用设备 | 重启后可自动启动 |
|---|---|---|
| 无线调试 | Android 11+ 与 Android TV | 可以 |
| 电脑 ADB | 所有设备 | 不可以 |
| Root | 已 root 的设备 | 可以 |

1. 安装并打开 Shizuku+。
2. 启动服务，各种方式的步骤见[服务连接指南](https://github.com/thejaustin/ShizukuPlus/wiki/Service-Connection)（英文）。
3. 打开使用 Shizuku 的应用，在它请求权限时允许。

在 Android 16 及以上版本，还会请求本地网络权限，手机需要用它找到自己的无线调试。

## 帮助

<details>
<summary><b>应用找不到 Shizuku+</b></summary>
<br>

多数应用按原版包名查找 Shizuku，而 Shizuku+ 使用自己的包名（`af.shizuku.plus.api`）。**Compat Hub（兼容中心）** 是一个小型配套应用，它使用原版包名并转发请求。

1. 启动 Shizuku+ 服务。
2. 在主页使用 **Compat Hub** 卡片安装它。
3. 重新打开该应用。

它占用原版 Shizuku 的包名，因此两者不能同时安装。也可以改用 Drop-In 版本。

</details>

<details>
<summary><b>服务无法启动，或经常停止</b></summary>
<br>

先打开**服务医生**，它会检查常见原因并提供修复方法。如果能启动但无法持续运行，请确认**看门狗**已开启。错误信息可在[错误参考](https://github.com/thejaustin/ShizukuPlus/wiki/Service-Connection#error-reference)（英文）中查找。

</details>

<details>
<summary><b>想使用 Dhizuku 模式</b></summary>
<br>

开始前请先备份安全文件夹和工作资料中的内容：激活过程曾经清除过已有的安全文件夹（[#688](https://github.com/thejaustin/ShizukuPlus/issues/688)）。开启期间，Android 会阻止新建安全文件夹、工作资料等。

</details>

## 安全吗？

- **每个应用都需要你批准。** 请只允许你信任的应用：获得完整权限后，它能做到通过 ADB 连接的电脑所能做的大部分事情。
- **没有广告、账号或跟踪。** 应用联网只用于检查更新和获取本仓库的公开应用列表。崩溃报告需要你另外安装并开启插件，可选的病毒扫描查询需要你自己的密钥。
- **备份不包含 ADB 密钥**，也不包含你已授权的应用列表。

详情见 [PRIVACY.md](docs/PRIVACY.md)（英文）。本项目借助 AI 编程工具开发，见 [AI_ATTRIBUTIONS.md](AI_ATTRIBUTIONS.md)。

## 开发者指南

为 Shizuku 开发的应用可直接用于 Shizuku+。要使用额外的 Plus API，请见 [Shizuku+-API](https://github.com/thejaustin/ShizukuPlus-API)。

## 🙏 致谢与许可

Shizuku+ 是一个社区驱动的增强项目，fork 自 [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku)，而后者本身又 fork 自最初的 [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku)。本项目与原 RikkaApps 团队无隶属关系。

感谢以下上游贡献者与项目，他们的工作使 Shizuku+ 得以存在：

- **[RikkaApps / Rikka](https://github.com/RikkaApps)** —— 奠定了 Shizuku 项目及其优雅的 API 设计。
- **[thedjchi](https://github.com/thedjchi)** —— 提供了中间 fork 与易用性改进，并承接了 **Android 17（SDK 37）兼容性** 工作，Shizuku+ 的 A17 支持正是由此改编而来。
- **[kerneldroid / Nightzuku](https://github.com/kerneldroid/Nightzuku)** —— Android 17 隐藏 API `deviceId` 兼容方案（`Android17Compat` / `InstalledPackagesCompat` 反射层）以及本地网络保护处理方式的源头，本 fork 的 A17 支持即由此演化而来。
- **[rushiranpise / Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next)** —— 高可靠性分支，贡献了看门狗自动恢复、持久 TCP 处理、Google TV 遥控配对优化以及跨应用更新重置 APK 观察者的稳定性方案。
- **[HmnDev-Tech / Shevery](https://github.com/HmnDev-Tech/shevery)** —— 启发了现代 Jetpack Compose M3 Expressive 布局、独立包命名空间隔离、生物识别安全门禁与模块化扩展架构。
- **[roro2239 / Stellar](https://github.com/roro2239/Stellar)** —— 启发了多维细粒度权限控制与伴随生命周期启动绑定的架构思路。
- **[LandonMoran](https://github.com/LandonMoran)** —— 将 Nightzuku 的 Android 17 支持移植进 thedjchi fork，并在**实体 Android 17 设备上端到端验证**（配对、服务启动与已授权应用列表），这正是 Shizuku+ 移植所依据的实机验证。
- **[Muntashir Akon](https://github.com/MuntashirAkon)** 与 **[DP-Hridayan](https://github.com/DP-Hridayan)** —— 提供了 aShell You 代码库，启发了终端、代码片段与 shell 自动化功能。
- **[iamr0s](https://github.com/iamr0s)** —— 提供了 Dhizuku，实现统一的设备所有者特权模式；以及 AndroidAppProcess，用于独立的 Java 进程执行。
- **[pascua28](https://github.com/pascua28)** —— 提供了三星原生 System UID 1000 提权集成。
- **[ShizukuExt-SystemUID](https://github.com/ShizukuExt)** —— 提出了超越常规限制的系统性 UID 1000 提权构想。
- **[XiaoTong6666 / Sui](https://github.com/XiaoTong6666/Sui)** 与 **[RikkaApps / Sui](https://github.com/RikkaApps/Sui)** —— 提供了系统级超级用户接口架构与 root 桥接思路。
- **[timschneeb / awesome-shizuku](https://github.com/timschneeb/awesome-shizuku)** —— 维护了 Shizuku 生态兼容应用的索引与目录。

### 上游与姐妹项目

| 项目 | 作用 |
| --------- | ------ |
| [Shizuku](https://github.com/RikkaApps/Shizuku)<br>作者：RikkaApps / Rikka<br>Apache 2.0 | 奠定特权进程架构 |
| [Shizuku（fork）](https://github.com/thedjchi/Shizuku)<br>作者：thedjchi<br>Apache 2.0 | 带易用性改进的中间 fork；承接了 Shizuku+ 所改编的 Android 17 兼容工作 |
| [Nightzuku](https://github.com/kerneldroid/Nightzuku)<br>作者：kerneldroid<br>Apache 2.0 | Android 17 隐藏 API `deviceId` + 本地网络保护兼容方案的源头 |
| [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next)<br>作者：rushiranpise<br>Apache 2.0 | 高可靠性 fork：看门狗自动恢复、TCP 持久化与 APK 重新监听更新 |
| [ShizukuTendCF](https://github.com/frdminc/ShizukuTendCF)<br>作者：djbclark (Freedom Included)<br>Apache 2.0 | 服务端、安装与恢复流程的安全加固；托管式 Drop-In 工作（合并中，#722）；发布签名的 CI 加固 |
| [Shevery](https://github.com/HmnDev-Tech/shevery)<br>作者：HmnDev-Tech<br>Apache 2.0 | 现代 Compose UI、生物识别门禁与模块化扩展启发 |
| [Stellar](https://github.com/roro2239/Stellar)<br>作者：roro2239<br>MPL-2.0 | 细粒度多维权限体系与伴随生命周期绑定启发 |
| [Shizuku（fork）](https://github.com/pascua28/Shizuku)<br>作者：pascua28<br>Apache 2.0 | 三星 UID 1000 系统执行利用 |
| [ShizukuExt-SystemUID](https://github.com/ShizukuExt)<br>作者：ShizukuExt Team<br>Apache 2.0 | 系统 UID 提权构想 |
| [Dhizuku](https://github.com/iamr0s/Dhizuku)<br>作者：iamr0s<br>GPL-3.0 | Dhizuku 模式所依据的设备所有者 binder 共享思路 |
| [Dhizuku-API](https://github.com/iamr0s/Dhizuku-API)<br>作者：iamr0s<br>MIT | 让 Dhizuku 应用与 Shizuku+ 通信的接口文件 |
| [AndroidAppProcess](https://github.com/iamr0s/AndroidAppProcess)<br>作者：iamr0s<br>LGPL-3.0 | 独立的高特权 Java 进程包装 |
| [aShell You](https://github.com/DP-Hridayan/aShellYou)<br>作者：DP-Hridayan / Muntashir Akon<br>GPL-3.0 | 特权 shell 执行与脚本终端功能启发 |
| [Sui](https://github.com/XiaoTong6666/Sui)<br>作者：XiaoTong6666 / RikkaApps<br>GPL-3.0 | 超级用户接口架构与 root 桥接设计 |
| [awesome-shizuku](https://github.com/timschneeb/awesome-shizuku)<br>作者：timschneeb<br>CC-BY-SA 3.0 | Shizuku 应用的社区目录，用于确定内置应用列表要收录哪些应用（不复制其描述文字） |
| [shizuku-modules](https://github.com/rushiranpise/shizuku-modules)<br>作者：rushiranpise<br>未注明许可证 | Shizuku 项目索引，用于为内置应用列表查找应用 |

### 开源库

<details>
<summary><b>显示所有开源库</b></summary>
<br>

| 库 | 许可证 |
| --------- | --------- |
| [AndroidX Jetpack](https://developer.android.com/jetpack)<br>作者：Google / AOSP | Apache 2.0 |
| [Material Components](https://github.com/material-components/material-components-android)<br>作者：Google | Apache 2.0 |
| [Material Symbols](https://fonts.google.com/icons)<br>作者：Google | Apache 2.0 |
| [Kotlin / Coroutines / Serialization](https://github.com/JetBrains/kotlin)<br>作者：JetBrains | Apache 2.0 |
| [RikkaX Libraries](https://github.com/RikkaApps)（appcompat、material、insets、html、recyclerview、preference、lifecycle、parcelablelist）<br>作者：Rikka | Apache 2.0 |
| [Hidden API / Refine](https://github.com/RikkaApps/HiddenApiRefinePlugin)<br>作者：Rikka | MIT (Refine) |
| [Mavericks (MvRx)](https://github.com/airbnb/mavericks)<br>作者：Airbnb | Apache 2.0 |
| [Lottie](https://github.com/airbnb/lottie-android)<br>作者：Airbnb | Apache 2.0 |
| [Coil](https://github.com/coil-kt/coil)<br>作者：Coil Contributors | Apache 2.0 |
| [Koin](https://github.com/InsertKoinIO/koin)<br>作者：Koin Contributors | Apache 2.0 |
| [Timber](https://github.com/JakeWharton/timber)<br>作者：Jake Wharton | Apache 2.0 |
| [libsu](https://github.com/topjohnwu/libsu)<br>作者：topjohnwu | Apache 2.0 |
| [AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass)<br>作者：LSPosed | Apache 2.0 |
| [libcxx](https://github.com/lsposed/libcxx)<br>作者：LSPosed / LLVM | Apache 2.0 + LLVM Exception |
| [AppIconLoader](https://github.com/zhanghai/AppIconLoader)<br>作者：Zhang Hai | Apache 2.0 |
| [BoringSSL (NDK)](https://github.com/vvb2060/BoringSSL_Android)<br>作者：vvb2060 / Google | Apache 2.0 / ISC |
| [Gson](https://github.com/google/gson)<br>作者：Google | Apache 2.0 |
| [LeakCanary](https://github.com/square/leakcanary)<br>作者：Square | Apache 2.0 |
| [AboutLibraries](https://github.com/mikepenz/AboutLibraries)<br>作者：Mike Penz | Apache 2.0 |
| [Bouncy Castle](https://www.bouncycastle.org/)<br>作者：Legion of Bouncy Castle | MIT |
| [Sentry Android SDK](https://github.com/getsentry/sentry-java)<br>作者：Sentry | MIT |
| [SQLite (C Recovery API / CLI)](https://sqlite.org/)<br>作者：D. Richard Hipp / SQLite Consortium | Public Domain |

</details>

完整许可证文本与各库详情：[OPEN_SOURCE_LICENSES.md](OPEN_SOURCE_LICENSES.md) | [NOTICE](NOTICE)

## 📃 许可证

[Apache 2.0](LICENSE)

### 贡献者

感谢每一位为 Shizuku+ 贡献代码、翻译与测试的人：

**代码贡献者**

| 贡献者 | 贡献内容 |
|-------------|--------------|
| [thejaustin](https://github.com/thejaustin) | 项目创始人兼首席维护者 —— 全部核心 Plus 功能、界面/交互与基础设施 |
| [thedjchi](https://github.com/thedjchi) | 中间 fork 基座；Android 17（SDK 37）兼容性奠基工作 |
| [Kevin Doremy](https://github.com/KevinDoremy) | 死代码清理、无用 import 清理、布局与类重构 |
| [Ryfter](https://github.com/Ryfter) | mDNS 超时改进、前台服务子类型重构、通知体验 |
| [vvb2060](https://github.com/vvb2060) | AGP 构建系统更新、LTO 优化、许可证澄清 |
| [Haruue Icymoon](https://github.com/haruue) | 文档与 README 改进 |
| [djbclark](https://github.com/djbclark) | 服务端安全：每次调用都检查权限范围，更安全的安装、恢复与更新 (#739–#746)；权限设置在重启后不丢失 (#594、#595)；每次启动只弹出一次「允许 USB 调试」(#592)；Android 17 用户列表与本地网络授权 (#731、#734)；ADB 密钥固定的基础工作 (#783)；原生 API 修复与 Fork 迁移指南 (#572–#582) |
| [Enursha](https://github.com/Enursha) | BinderContainer keep 规则与向原生客户端投递 binder；修复管理器「未运行」状态 (#307, #308) |
| [udmodz0](https://github.com/udmodz0) | 生态工具、仓库自动化与 awesome-shizuku 维护；底部导航留白修复 (#644) |
| [Beatrice-betty](https://github.com/Beatrice-betty) | 为 MT 管理器等客户端提供旧版 `rish` 支持；补全中文翻译 (#612) |
| [annadostoevskaya](https://github.com/annadostoevskaya) | 面向大屏的 AI Core+ 窗口层级流式导出，含 bounds、package、editable 属性 (#759) |
| [MusiCode1](https://github.com/MusiCode1) | ADB 代理返回退出码、浅色主题可读性、AI Core+ 桥接重连 (#774、#775、#776) |
| [mcytd-trumpet](https://github.com/mcytd-trumpet) | 运行时间格式、设置页标题可读性、主页编辑模式泄漏修复 (#738)；中文翻译 (#737、#781、#788) |
| [Y8765](https://github.com/Y8765) | 应用列表中的 ShizuShot 条目 (#790) |

**翻译贡献者**

| 语言 | 贡献者 |
|----------|-------------|
| 阿塞拜疆语 | [Figim](https://github.com/Figim) |
| 巴西葡萄牙语 | [odorizzioficial](https://github.com/odorizzioficial)、[ViictorNunes](https://github.com/ViictorNunes)、[Gabriel Loko](https://github.com/gabriellokoh)（Crowdin 修正） |
| 简体中文 | [Yizutt](https://github.com/Yizutt)、[JeffioZ](https://github.com/JeffioZ)、[qianyumeng0228](https://github.com/qianyumeng0228)、[Beatrice-betty](https://github.com/Beatrice-betty)、[YW-noob](https://github.com/YW-noob)、[mcytd-trumpet](https://github.com/mcytd-trumpet) |
| 繁体中文 | [Yizutt](https://github.com/Yizutt)（AI 辅助） |
| 韩语 | [lightcorejs777](https://github.com/lightcorejs777) |
| 希伯来语 | [MusiCode1](https://github.com/MusiCode1)（AI 辅助） |
| 乌克兰语 | [insabon](https://github.com/insabon)、[AmakerGame](https://github.com/AmakerGame) |
| 乌尔都语 | [hamzaharoon1314](https://github.com/hamzaharoon1314) |
| 法语 | [Ryfter](https://github.com/Ryfter)、[T. Clement](https://github.com/thibaultclement) |
| 越南语 | [ThePrimalPea](https://github.com/ThePrimalPea) |
| 菲律宾语 | [IverCoder](https://github.com/IverCoder) |
| 意大利语 | [Dany-coder778](https://github.com/Dany-coder778) |
| 日语 | [MES-mitutti](https://github.com/MES-mitutti) |

*还有更多通过 [Crowdin](https://crowdin.com/project/ShizukuPlus) 参与社区翻译的人 —— 感谢所有译者！*

### 鸣谢
- 特别感谢 **AkayamiShurui42** 主动进行安全研究并提供稳定性补丁（参考：#239）。
- 感谢 **AlexeiCrystal** 发现 MIUI 崩溃 bug，并建议为旧版应用采用 Compat Hub 变通方案（#241、#242）。
- 感谢 **ddnexus** 与 **kai-bash** 指出设备所有者恢复出厂设置的陷阱以及 Google 备份冲突（#237）。
- 感谢 **Kevinco1** 反馈 root 兼容应用检测问题（#243）。
- 感谢 **aragortsantiago6-beep**、**Scoop2389**（Pixel 9a）与 **ConversionRituals**（小米）进行实体机 Android 16/17 测试、提交崩溃报告与日志，推动了 SDK 37 隐藏 API 与本地网络保护的兼容性修复（#317、#323）。
- 感谢 **gmm96** 跨多个构建进行多轮 logcat 调试，定位到 Cached Apps Freezer 的 binder 投递 bug（#371）。
- 感谢 **[odorizzioficial](https://github.com/odorizzioficial)** 提供完整的巴西葡萄牙语翻译（#409），并提交关于三星「休眠应用」看门狗冻结的详细报告（#415）。
- 感谢 **[deathgamer29016](https://github.com/deathgamer29016)** 定位三星 One UI 8 / Android 16 下 Dhizuku 模式授权回退问题（#670）。
- 感谢 **[alexyao2015](https://github.com/alexyao2015)** 反馈 Pixel 9 Android 17 无线 ADB 自定义端口持久化问题（#668）。
- 感谢 **[NickShlyft05](https://github.com/NickShlyft05)** 提供摩托罗拉 Moto G Power Android 16 实体机手动崩溃日志（#649）。
- 感谢 **[0xlne](https://github.com/0xlne)** 提供包名随机化与企业配置文件隐身检测的架构思路（#469）。
- 感谢 **[starboyopunole](https://github.com/starboyopunole)** 协调 Awesome-Shizuku 社区并推进生态工具集成。
- 感谢提交问题反馈与建议最多的用户：[tomekkowal197](https://github.com/tomekkowal197)、[BuddhaDiedLaughing](https://github.com/BuddhaDiedLaughing)、[AlexeiCrystal](https://github.com/AlexeiCrystal)、[rienfromtheindex](https://github.com/rienfromtheindex)、[rvncore](https://github.com/rvncore)、[GreenMystic](https://github.com/GreenMystic)、[adityamall3181](https://github.com/adityamall3181)、[Bryancyriel7](https://github.com/Bryancyriel7)、[pquantin](https://github.com/pquantin)、[yiyoh255-ctrl](https://github.com/yiyoh255-ctrl)、[Golphin0](https://github.com/Golphin0)、[Freddyto25](https://github.com/Freddyto25)、[millerb0212](https://github.com/millerb0212)。
- 感谢 [FKXshadow](https://github.com/FKXshadow) 反复耐心地测试导航栏与应用页面（#700、#787）。

## 🇨🇳 简体中文（zh-rCN）本地化

> **想贡献中文？请到下游仓库 👉 [Yizutt/ShizukuPlus](https://github.com/Yizutt/ShizukuPlus) 提交 issue 或 pull request。我们会每日定时检查反馈与提交。**

### 覆盖度

具体数字会随每次翻译合并而变，因此不写死在本页。用仓库自带的脚本随时查：

```bash
python3 scripts/i18n/missing_keys.py zh-rCN   # 列出尚未翻译的 key
python3 scripts/i18n/missing_keys.py zh-rTW
python3 scripts/i18n/coverage.py             # 重新生成 TranslationCoverage.kt
```

已本地化的模块目录：`manager`、`core/ui`、`compat`，每个目录下各有 `strings.xml` 等文件；未经复核的机器草稿放在 `values-<locale>/strings_machine_translated.xml`。

人工复核与机器草稿的比例可以在应用内“设置 → 参与翻译”处看到，它读的是 `TranslationCoverage.kt`（由 `scripts/i18n/coverage.py` 生成）。

> 机器草稿功能可用但尚未经母语者复核。复核后请把条目移入 `strings.xml` 并从机器草稿文件中删除（同一个 key 只能存在于一个文件，否则构建报重复资源错误）。详见上游 [`TRANSLATING.md`](TRANSLATING.md)。

### 尚未覆盖的内容

| 项目 | 状态 | 说明 |
|------|------|------|
| 硬编码字符串 | 建议项 1 处 | 界面中仍有 1 处文本直接硬编码在代码里，无法通过资源文件汉化；需上游改动代码，故不在本地化范围内 |
| `translatable="false"` 条目 | 有意不翻译 | 这些条目为调试/内部标识用途，按上游约定不参与本地化 |
| 引用型数组（`@string/`） | 有意不翻译 | 仅引用其它字符串，随其指向的条目一并生效 |
| 枚举型数组值（如 `none` / `open_app` / `DEFAULT`） | 有意不翻译 | 属于程序判定用的取值，翻译会破坏功能 |
| 品牌与技术专名 | 有意保留原文 | 如 **Shizuku+**、**AMOLED+**、**Material You**、**ADB**、**Shizuku+**、**One UI**、**Hex Installer**、**Magisk**、**Dhizuku** 等 |
| 英文文档 | 未翻译 | 上游的 `docs/`、`CHANGELOG.md` 等仍为英文；本文件提供中文 README 入口 |

### 术语与规范

中文译文的本地化约定：

- **逐条翻译**：每一条译文都需要独立核对，译文与英文基准逐 key 对应，不做整段批量替换。
- **只汉化界面资源**：仅写入 `*/src/main/res/values-zh-rCN/*.xml`，不触碰 Kotlin/Java/Gradle/Manifest/CI 等文件。
- **保留其它语言**：`values-<其它语言>/`、`values-night/`、`values-v31/` 等一律不改动，只做中文新增。
- **占位符与转义原样保留**：`%1$s`、`%d`、字面 `\n`、`\'`、CDATA、HTML 标签等不做改译。校验脚本：`python3 scripts/i18n/check_translations.py manager/src/main/res core/ui/src/main/res compat/src/main/res`。
- **品牌加号不可丢失**：如 `Shizuku+` 的 `+`；`Shizuku+`、`ADB`、`Wi-Fi`、`TCP`、`root`、`rish`、`Sentry` 等品牌与技术名词不翻译。
- **不引入过期 key**：英文基准删除的 key，对应的译文也应一并删除，否则会与上游清理脱节。

### 反馈与贡献方式

1. **推荐方式**：在 [Crowdin](https://crowdin.com/project/ShizukuPlus) 上参与翻译，每周会有自动化 PR 把新译文带回仓库，同时覆盖简体与繁体。
2. 或到 **[Yizutt/ShizukuPlus](https://github.com/Yizutt/ShizukuPlus)** 提交 issue（描述问题界面与位置，最好附截图）。
3. 或直接提 pull request 修改 `values-zh-rCN/*.xml`（请基于最新 `master`）。
4. 每日定时任务会检查新增反馈与提交，并同步上游英文变更后跟进处理。