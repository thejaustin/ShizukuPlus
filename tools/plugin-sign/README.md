# Plugin signing

`sign_plugin.py` signs plugin artifacts (`.spp` / `.sjs`) with Ed25519 so the app's
`PluginSignatureVerifier` accepts them. Needs Python 3 and `cryptography`
(Termux: `pkg install python-cryptography`).

## One-time: generate the release key

    python3 tools/plugin-sign/sign_plugin.py keygen --out-dir ~/.keys/shizukuplus-plugins

- Writes `plugin-signing-private.pem` (mode 600) and `plugin-signing-public.txt`; never overwrites.
- Keep the private key OUT of the repo. Back it up somewhere private and store its PEM
  contents as a GitHub Actions secret `PLUGIN_SIGNING_KEY` (workflows not wired yet).
- Set the printed public key as the repo variable / Gradle property `PLUGIN_PUBLIC_KEY`
  (`-PPLUGIN_PUBLIC_KEY=...`). Format: Base64 of the raw 32-byte Ed25519 public key
  (not PEM, not X.509/SPKI). Release builds fail when it is blank.

## Sign and verify

    python3 tools/plugin-sign/sign_plugin.py sign \
      --key ~/.keys/shizukuplus-plugins/plugin-signing-private.pem \
      --artifact sentry.spp --manifest-entry entry.json --write

`entry.json` is one element of the repository manifest's `plugins` array (id, version,
versionCode, minAppVersionCode, runtime, entryClass, permissions, artifactUrl, ...). `sign`
fills in `sha256` (lowercase hex), `signature` (Base64, 64 bytes) and `sizeBytes`. Without
`--write` it prints the updated entry. In CI, omit `--key` and export `PLUGIN_SIGNING_KEY`
with the PEM text.

    python3 tools/plugin-sign/sign_plugin.py verify \
      --pubkey "$PLUGIN_PUBLIC_KEY" --artifact sentry.spp --manifest-entry entry.json

## What is signed

UTF-8, joined with `\n`, no trailing newline:

    shizuku-plugin-v1
    id=...  version=...  versionCode=...  runtime=dex|js
    entryClass=...  minAppVersionCode=...  sha256=<artifact hex>
    permissions=<sorted, comma-joined>

For `dex` plugins `entryClass` is the app's pinned class for that id (the tool fills it in and
rejects unknown ids), so leave it empty or equal to the pinned class in the manifest. Changing
any field, or one byte of the artifact, invalidates the signature. Re-sign every plugin
whenever any field changes.

## Drift check

`python3 tools/plugin-sign/sign_plugin.py selftest` rebuilds the payload from the TEST fixture in
`manager/src/test/resources/plugin-signing/` (TEST key only, never a real key) and compares it
with `expected-payload.txt`; `PluginSigningFixtureTest` checks the same fixture against the
app's verifier. If you change `signedMessage`, regenerate the fixture with the tool.

## Existing installs

Plugin records installed before the signed-descriptor change have no signature and fail
re-verification at load time. Users must uninstall and reinstall those plugins from a repository
whose manifest was signed with this tool.
