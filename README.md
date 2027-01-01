<div align="center">

# Shizuku+

**Let the apps you trust do more on Android, without rooting your phone.**

[![Stars](https://img.shields.io/github/stars/thejaustin/ShizukuPlus?style=flat-square&logo=github&label=Stars&color=7d7519&labelColor=5c5612)](https://github.com/thejaustin/ShizukuPlus/stargazers)
[![Downloads](https://img.shields.io/badge/dynamic/regex?url=https%3A%2F%2Fraw.githubusercontent.com%2Fthejaustin%2Fthejaustin%2FHEAD%2FREADME.md&search=DL%3AShizukuPlus%20--%3E%28%5B%5E%3C%5D%2B%29%3C&replace=%241&style=flat-square&label=Downloads&color=a85f1c&labelColor=805020)](https://github.com/thejaustin/ShizukuPlus/releases)
[![Stable release](https://img.shields.io/github/v/release/thejaustin/ShizukuPlus?style=flat-square&label=Stable&color=2e8b57&labelColor=1f5f3b)](https://github.com/thejaustin/ShizukuPlus/releases/latest)
[![Newest build](https://img.shields.io/github/v/release/thejaustin/ShizukuPlus?include_prereleases&sort=date&style=flat-square&label=Newest%20build&color=3060bf&labelColor=204080)](https://github.com/thejaustin/ShizukuPlus/releases)
[![License](https://img.shields.io/github/license/thejaustin/ShizukuPlus?style=flat-square&label=License&color=5a6375&labelColor=2e3340)](LICENSE)

[Download](#download) · [Get started](#getting-started) · [Features](#what-it-adds) · [Help](#help) · [Privacy](#is-it-safe) · [Developers](#developer-guide)

**English** · [简体中文](README.zh-CN.md) · [Help translate](https://crowdin.com/project/ShizukuPlus)

</div>

<details>
<summary><b>Update:</b> Stable Release is heading your way... soon... have had some more issues creep up on me that I want to fix firsthand.</summary>
<br>

Pre-releases are back in the meantime.

I've been in the process of simplifying, restructuring, and improving the code quality, and visual quality of the app locally.

Releases have been, and will be less frequent as I'm doing more local testing before pushing releases.
Pre-releases will return for simple things like bugs, crashes, issues and such.

I'm creating more checkpoints for myself and this project as I shift my focus to stability and improvement in visual quality & user experience ahead of new feature implementation.

It's time to truly stabilize things instead of simply moving forward with development at lightspeed.
Thank you for your patience, and much love to you all!

</details>

## What is this?

Some apps need more access than Android normally gives them: freezing bloatware, installing apps silently, changing hidden settings. The usual answer is rooting your phone. [Shizuku](https://github.com/RikkaApps/Shizuku) is the other answer.

Technically, it runs a small service with the same rights as ADB (or root, if you have it) and lets approved apps call Android's system APIs through it. Think of it like running a program as administrator on a computer, except you choose which apps get that access, and you can take it back whenever you want.

**Shizuku+ is my fork of it**, built on [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku). It works with the same apps and adds the things I kept wanting: help when the service won't start, a way to bring it back when it stops, more say over what each app can do, and a fresh Material 3 Expressive look.

It's a hobby project and still rough around the edges in places. [Feature status](docs/feature-status.md) is where I'm honest about what works and what doesn't yet.

## What it adds

- **[Service Doctor](docs/features.md#when-something-goes-wrong)**: finds out why the service won't start or keeps stopping, and offers a fix.
- **[Watchdog](docs/features.md#when-something-goes-wrong)**: starts the service again when it stops, even when your phone puts the whole app to sleep.
- **[Limits for each app](docs/features.md#managing-apps)**: let an app manage packages but not run shell commands, for example. The riskiest access stays off until you turn it on.
- **[Dhizuku Mode](docs/features.md#root-dhizuku-and-theming)**: runs apps made for Dhizuku, like Hail and OwnDroid, without a computer or root. Android blocks things like Secure Folder while it's on, so [read this first](docs/features.md#root-dhizuku-and-theming).
- **[Help for root apps](docs/features.md#making-existing-apps-work-better)**: some apps that expect root can use Shizuku+ instead. Not everything can work this way.
- **[App tools](docs/features.md#managing-apps)**: back up, restore and freeze apps, or change access for a bunch of them at once.
- **[Your look](docs/features.md#look-and-feel)**: AMOLED black, a One UI style, and a floating navigation bar you can rearrange.

You can switch all of it off. The [full feature list](docs/features.md) has the details and where to find everything, and [this comparison](docs/compare.md) includes what other forks do better.

## Download

**[Get Shizuku+ from GitHub Releases](https://github.com/thejaustin/ShizukuPlus/releases)**, and take the file named `Shizuku+-<version>.apk`. It installs next to stock Shizuku.

New builds come out as pre-releases first, and stable releases follow. Want the calmer option? Get the [latest stable release](https://github.com/thejaustin/ShizukuPlus/releases/latest).

<details>
<summary><b>What are the other files for?</b></summary>
<br>

| File | When you'd want it |
|---|---|
| `Shizuku+-Drop-In-<version>.apk` | You want to replace stock Shizuku. It uses stock's package name (`moe.shizuku.privileged.api`), so apps that only look for that find it. You can't have both installed. |
| `Shizuku+-Compat-Hub-<version>.apk` | An app can't find the main app. You can also install this one from inside Shizuku+. Not needed with the Drop-In. |
| `Shizuku+-Dhizuku-Compat-<version>.apk` | You use Dhizuku Mode with an app built on an older Dhizuku library, like Amarok 0.10.1. It can't be installed next to the real Dhizuku app. |

</details>

## Getting started

You need **Android 7 or newer**. It supports up to Android 17. Pick the way to start that fits your phone:

| Way to start | Works on | Can start by itself after a reboot |
|---|---|---|
| Wireless debugging | Android 11+ and Android TV | Yes |
| Computer with ADB | Every device | No |
| Root | Rooted devices | Yes |

1. Install Shizuku+ and open it.
2. Start the service. The [Service Connection guide](https://github.com/thejaustin/ShizukuPlus/wiki/Service-Connection) walks through each way.
3. Open an app that uses Shizuku and allow it when it asks.

On Android 16 and newer, you'll also be asked for local network access. That's how your phone finds its own wireless debugging.

## Help

<details>
<summary><b>An app can't find Shizuku+</b></summary>
<br>

Most apps look for Shizuku by its original package name, and Shizuku+ has its own (`af.shizuku.plus.api`) so both can be installed. The **Compat Hub** is a tiny helper that takes the original name and passes requests along. Think of it as mail forwarding.

1. Start the Shizuku+ service.
2. On Home, use the **Compat Hub** card to install it.
3. Open the other app again.

It takes stock Shizuku's name, so you can't have both of those installed. The Drop-In build is the other way to do it.

</details>

<details>
<summary><b>The service won't start, or keeps stopping</b></summary>
<br>

Open the **Service Doctor** first. It checks the usual causes, like battery saving, Samsung's Auto Blocker and wireless debugging being off, and offers a fix for what it finds. If the service starts fine but doesn't stay on, check that the **Watchdog** is turned on.

Seeing an error message? Look it up in the [error reference](https://github.com/thejaustin/ShizukuPlus/wiki/Service-Connection#error-reference).

</details>

<details>
<summary><b>I want to use Dhizuku Mode</b></summary>
<br>

Back up anything in Secure Folder or a work profile before you start, and read [what Android blocks while it's on](docs/features.md#root-dhizuku-and-theming). Then start the service, search for "Dhizuku" in Settings, and tap "Activate now".

</details>

Still stuck? [SUPPORT.md](SUPPORT.md) says where to ask and what to include.

## Is it safe?

Fair question, since this app hands out powerful access and a lot of it was written with AI tools.

- **You approve every app.** Only allow ones you trust: with full access, an app can do most of what a computer connected over ADB can.
- **No ads, accounts or tracking.** The app goes online for update checks and a public app list from this repo. Crash reports need a separate add-on that you install and turn on, and the optional virus scanner lookups need your own key.
- **Backups never include your ADB key** or the list of apps you allowed.

[PRIVACY.md](docs/PRIVACY.md) has the full details, with links to the code so you can check for yourself. Found a security problem? Please report it privately, as described in [SECURITY.md](SECURITY.md).

## How it's made

I build this on my phone with AI coding assistants, and review and test before it ships. [AI_ATTRIBUTIONS.md](AI_ATTRIBUTIONS.md) says which tools did what.

Bug reports, translations and pull requests are all welcome, and [CONTRIBUTING.md](CONTRIBUTING.md) is the place to start. Replies can take me a little while, but I do read them.

## Developer guide

Apps built for Shizuku work with Shizuku+ as they are. To use the extra Plus APIs, start with [Shizuku+-API](https://github.com/thejaustin/ShizukuPlus-API), which is under the MIT License.

## Find your way around

| I want to... | Go to |
|---|---|
| See every feature and where it is | [Full feature list](docs/features.md) |
| Know what works and what doesn't yet | [Feature status](docs/feature-status.md) |
| Compare it with other forks | [How Shizuku+ compares](docs/compare.md) |
| See what changed | [Changelog](CHANGELOG.md) |
| Read the guides | [Wiki](https://github.com/thejaustin/ShizukuPlus/wiki) |
| See what each Plus API does | [Plus API reference](https://github.com/thejaustin/ShizukuPlus/wiki/Plus-API-Reference) |
| Know how it differs under the hood | [Shizuku vs. Shizuku+](docs/comparison_shizuku_vs_plus.md) |
| Move my own Shizuku fork over | [Fork migration](FORK_MIGRATION.md) |
| Help translate | [Translating](TRANSLATING.md) |

## Thank you

Shizuku+ wouldn't exist without [RikkaApps](https://github.com/RikkaApps/Shizuku), who made Shizuku, and [thedjchi](https://github.com/thedjchi/Shizuku), whose fork this is built on. Thank you as well to everyone who has sent code, translations, logs and patient bug reports. You're all in [CREDITS.md](CREDITS.md).

Shizuku+ isn't affiliated with the original RikkaApps team.

If it saved you a headache, you can [sponsor me on GitHub](https://github.com/sponsors/thejaustin) or [buy me a coffee](https://buymeacoffee.com/thejaustin). Nothing in the app is locked behind it, and it never asks.

## License

[Apache 2.0](LICENSE). You can use, change and share the code, including in your own projects, as long as you keep the license and credits. Notices for the code it builds on are in [NOTICE](NOTICE) and [OPEN_SOURCE_LICENSES.md](OPEN_SOURCE_LICENSES.md).
