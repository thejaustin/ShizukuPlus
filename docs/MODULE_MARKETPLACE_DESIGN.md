# Module marketplace: design

Status: design, nothing built yet (2026-12-09). Written so a fresh session can implement it phase by phase.

## Goal

A "+" button in the Modules screen opens a browsable, searchable catalogue of modular components, from official
Shizuku+ modules to third-party projects on GitHub, in the style of Morphe patch sources, KernelSU/Magisk module
repos, and Shizuku app stores (ShizuStore, awesome-shizuku). Privacy, security and per-module control come first.

## Today

- `module/ExternalModuleManager.kt` finds installed APKs answering `af.shizuku.plus.action.BIND_MODULE`, and binds one
  only if its signing certificate equals the manager's. Only the AI module uses it.
- `plugin/PlusFeatureRegistry.kt` registers built-in features (Scripting). `settings/ModulesSettingsFragment.kt` lists them.
- No catalogue, no download, no per-module settings.

## Three classes of module (different trust models)

| Class | What it is | Trust and enforcement |
| --- | --- | --- |
| Official APK module | Our own APKs (AI module). Same signing cert, bound through `ACTION_BIND_MODULE`. | Keep **same-signature only**. A third-party APK must never receive the manager's bound binder. |
| Third-party Shizuku app | Any app that uses Shizuku (ShizuStore catalogue, awesome-shizuku). | Reuse Shizuku's existing per-app grant/revoke (and temporary grants, issue #699). The marketplace installs or links out; it adds no second permission system. |
| Script module | Zip with `module.prop` (+ `action.sh`, `service.sh`, optional WebUI), the Nightzuku/Shevery/Xhizuku ADB-module format. | **Dangerous**: a script runs as uid 2000 and can do anything shell can. See below. |

### Honest controls for script modules

Do not show toggles such as "network" or "packages" as if they were enforced: nothing sandboxes a shell script.
Enforceable controls (all per module, all stored locally):

- installed / removed
- `service.sh` at boot: **off by default**
- `action.sh`: only on an explicit tap
- WebUI shell bridge (`usesShellBridge`): **off by default**
- auto-update: **off by default**
- script diff shown before install and before every update (update is blocked until the user accepts the diff)

Permissions the author declares (`shizukuplus-module.json`, `declares`) are shown labelled **"declared by the author,
not enforced"**. Real enforcement would need a command broker in the server, which is out of scope for phase 1-3.

## Index and sources

- Official index: a static `index.json` in a separate repo, **`ShizukuPlus-Modules`** (not this repo: every master push
  here cuts a prerelease, see CI rules), published via raw URL or GitHub Pages.
- Signed with an Ed25519 key that is **separate from the APK release key**; the public key is pinned in the app.
  `index.json` + `index.json.sig`; anti-rollback via a monotonically increasing `generation` and a `validUntil` field.
- Each entry pins the **sha256 of every release asset**. Prefer immutable GitHub releases (KernelSU Modules approach).
- Third-party sources: "+" then "Add source" with `owner/repo` or an index URL (Morphe style). Explicit "not reviewed"
  warning, trust-on-first-use key pinning with the fingerprint shown, easy removal.
- Topic discovery (`shizuku-modules`, `shizukuplus-modules`) feeds an **"Unreviewed" tier**, visually distinct, never
  installed without the diff review.

Entry (sketch):

```json
{
  "id": "example.module", "name": "Example", "summary": "...", "kind": "script|app|official",
  "author": "...", "source": "https://github.com/owner/repo", "license": "GPL-3.0",
  "versionCode": 3, "version": "1.2",
  "asset": {"url": "https://github.com/.../releases/download/v1.2/example.zip", "sha256": "...", "size": 12345},
  "minShizukuPlus": 1, "declares": ["network", "settings:write"],
  "antiFeatures": [], "screenshots": [], "tier": "official|community|unreviewed"
}
```

## Privacy rules

- Fetch **one static index**, not per-repo GitHub API calls (those leak interest and hit the 60/hour limit).
- Browsing is user-initiated; background refresh is opt-in; no telemetry, no account.
- Add the fetched hosts and data to `docs/PRIVACY.md`.

## Threat model (short)

| Threat | Mitigation |
| --- | --- |
| Tampered index | Ed25519 signature, pinned key, generation/anti-rollback |
| Swapped asset | per-asset sha256, immutable releases |
| Malicious author or compromised account | cannot be fully prevented: unreviewed tier, diff before install and update, auto-update off |
| Typosquatting / id clash | id must match the signed entry; reinstall under a different source is refused |
| Zip tricks | size and ratio limits, no `..` or absolute paths, one `module.prop`, same checks as hand installs |
| Over-trust in the UI | label claims as claims; never imply enforcement that does not exist |

## Phases

1. **Read-only**: index model + parser, signature and sha256 verification (unit tested), browse screen with search, "+" add
   source. No install, no execution.
2. Install script modules through the existing checks, per-module settings screen, diff review.
3. Third-party app tier: install via the system installer or Shizuku, link to per-app grants.
4. Optional later: server-side command broker to make declared permissions real; background update checks.

## Before implementing

- Read the actual Shevery API reference and Nightzuku source before claiming format compatibility (a search snippet is
  not a spec). Known so far: `module.prop` keys `id,name,version,versionCode,author,description,banner,webui,action,
  usesShellBridge`; `update.json` holds a manifest URL.
- Check how `scripting/` runs scripts today before writing a new executor.
- Work on a branch off HEAD: the main checkout has many uncommitted changes from other work.

## Sources consulted

KernelSU Modules developer portal (immutable releases, sha256 pinning, what it does not guarantee), Morphe Manager patch
sources (add by `owner/repo`, deep link, "only add sources you trust", signed bundles), Obtainium (per-app expected
signing cert hashes), ApkUp (F-Droid index v2, JAR signature, TOFU pinning), ShizuStore / awesome-shizuku (catalogue),
Shizuku-Next ADB modules doc (topic discovery, root `module.prop` check).
