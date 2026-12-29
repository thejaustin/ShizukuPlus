#!/usr/bin/env python3
"""ShizukuPlus plugin signing tool (Ed25519).

Mirrors manager/.../plugin/PluginSignatureVerifier.signedMessage and
PluginManager.verifyDescriptorSignature byte for byte. Only dependency: `cryptography`.

  keygen   --out-dir DIR
  sign     --key PRIV|env:PLUGIN_SIGNING_KEY --artifact FILE --manifest-entry ENTRY.json [--write]
  verify   --pubkey B64|FILE --artifact FILE --manifest-entry ENTRY.json
  package  --artifact FILE --manifest-entry ENTRY.json --out ADDON.zip   (one file for "Install from a file")
  selftest [--fixture-dir DIR]

Private key: PEM (PKCS#8). `--key` is a file path; if omitted, the PEM text is read from the
PLUGIN_SIGNING_KEY environment variable (for CI secrets).
Public key (PLUGIN_PUBLIC_KEY): Base64 of the raw 32-byte Ed25519 key (no PEM, no SPKI).
Signature: Base64 of the raw 64-byte Ed25519 signature. sha256: lowercase hex.
"""
import argparse
import base64
import hashlib
import json
import os
import re
import sys
import zipfile
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import (
    Ed25519PrivateKey,
    Ed25519PublicKey,
)

MAGIC = "shizuku-plugin-v1"
RUNTIMES = {"dex", "js"}
# Mirror of PluginManager.PINNED_ENTRY_CLASSES: .spp (dex) plugins sign the pinned class,
# whatever the manifest says. Checked against the Kotlin source by `selftest`.
PINNED_ENTRY_CLASSES = {
    "af.shizuku.plugin.sentry": "af.shizuku.plugin.sentry.SentryTelemetryPlugin",
}
ENV_KEY = "PLUGIN_SIGNING_KEY"
REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_FIXTURE = REPO_ROOT / "manager/src/test/resources/plugin-signing"
PLUGIN_MANAGER_KT = REPO_ROOT / "manager/src/main/java/af/shizuku/manager/plugin/PluginManager.kt"


def die(msg):
    print(f"error: {msg}", file=sys.stderr)
    sys.exit(1)


def sha256_hex(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def b64(data):
    return base64.b64encode(data).decode("ascii")


def public_b64(priv):
    raw = priv.public_key().public_bytes(
        serialization.Encoding.Raw, serialization.PublicFormat.Raw
    )
    return b64(raw)


def _utf16_key(s):
    # Kotlin String.sorted() compares UTF-16 code units.
    return s.encode("utf-16-be")


def build_payload(entry, sha256):
    """Exactly PluginSignatureVerifier.signedMessage, fed like PluginManager.install does."""
    pid = str(entry.get("id", "")).strip()
    runtime = str(entry.get("runtime", "dex"))
    if runtime.lower() not in RUNTIMES:
        die(f"unknown runtime {runtime!r} (expected dex or js)")
    runtime = runtime.lower()
    entry_class = str(entry.get("entryClass", "")).strip()
    if runtime == "dex":
        pinned = PINNED_ENTRY_CLASSES.get(pid)
        if pinned is None:
            die(f"unknown plugin id {pid!r}: the app refuses to install code plugins that are not pinned")
        if entry_class and entry_class != pinned:
            die(f"entryClass {entry_class!r} does not match pinned {pinned!r}")
        entry_class = pinned
    perms = [str(p).strip() for p in entry.get("permissions", [])]
    perms = sorted((p for p in perms if p), key=_utf16_key)
    lines = [
        MAGIC,
        f"id={pid}",
        f"version={entry.get('version', '1.0.0')}",
        f"versionCode={int(entry.get('versionCode', 1))}",
        f"runtime={runtime}",
        f"entryClass={entry_class}",
        f"minAppVersionCode={int(entry.get('minAppVersionCode', 0))}",
        f"sha256={sha256.strip().lower()}",
        f"permissions={','.join(perms)}",
    ]
    return "\n".join(lines).encode("utf-8")  # no trailing newline


def load_private(key_arg):
    if key_arg:
        pem = Path(key_arg).read_bytes()
    elif os.environ.get(ENV_KEY):
        pem = os.environ[ENV_KEY].encode()
    else:
        die(f"no key: pass --key FILE or set {ENV_KEY} to the PEM contents")
    try:
        key = serialization.load_pem_private_key(pem, password=None)
    except Exception as e:
        die(f"cannot read private key: {e}")
    if not isinstance(key, Ed25519PrivateKey):
        die("not an Ed25519 private key")
    return key


def load_public(arg):
    p = Path(arg)
    text = p.read_text() if p.is_file() else arg
    text = text.strip()
    try:
        raw = base64.b64decode(text, validate=True)
    except Exception:
        die("public key is not valid Base64")
    if len(raw) != 32:
        die(f"public key must be the raw 32-byte Ed25519 key in Base64 (got {len(raw)} bytes)")
    return Ed25519PublicKey.from_public_bytes(raw)


def load_entry(path):
    try:
        data = json.loads(Path(path).read_text())
    except Exception as e:
        die(f"cannot read manifest entry: {e}")
    if not isinstance(data, dict):
        die("manifest entry must be a single JSON object (one element of the 'plugins' array)")
    return data


def cmd_keygen(a):
    out = Path(a.out_dir).expanduser()
    priv_path = out / "plugin-signing-private.pem"
    pub_path = out / "plugin-signing-public.txt"
    out.mkdir(parents=True, exist_ok=True)
    for p in (priv_path, pub_path):
        if p.exists():
            die(f"{p} already exists; refusing to overwrite")
    key = Ed25519PrivateKey.generate()
    pem = key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    )
    fd = os.open(priv_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(pem)
    os.chmod(priv_path, 0o600)
    pub = public_b64(key)
    pub_path.write_text(pub + "\n")
    print(f"private key: {priv_path} (mode 600, keep it OFF the repo)")
    print(f"public key file: {pub_path}")
    print("PLUGIN_PUBLIC_KEY (Base64 of the raw 32-byte Ed25519 public key):")
    print(pub)


def cmd_sign(a):
    key = load_private(a.key)
    entry = load_entry(a.manifest_entry)
    sha = sha256_hex(a.artifact)
    sig = b64(key.sign(build_payload(entry, sha)))
    entry["sha256"] = sha
    entry["signature"] = sig
    if "sizeBytes" in entry or a.write:
        entry["sizeBytes"] = os.path.getsize(a.artifact)
    out = json.dumps(entry, indent=2, ensure_ascii=False) + "\n"
    if a.write:
        Path(a.manifest_entry).write_text(out)
        print(f"updated {a.manifest_entry}: sha256={sha}")
    else:
        sys.stdout.write(out)


def check(pub, artifact, entry):
    sha = sha256_hex(artifact)
    claimed = str(entry.get("sha256", "")).strip().lower()
    if len(claimed) != 64 or claimed != sha:
        return f"sha256 mismatch (artifact {sha}, manifest {claimed or 'empty'})"
    sig = str(entry.get("signature", "")).strip()
    try:
        raw = base64.b64decode(sig, validate=True)
    except Exception:
        return "signature is not valid Base64"
    if len(raw) != 64:
        return f"signature must be 64 bytes (got {len(raw)})"
    try:
        pub.verify(raw, build_payload(entry, claimed))
    except InvalidSignature:
        return "signature does not match descriptor + artifact"
    return None


def cmd_verify(a):
    err = check(load_public(a.pubkey), a.artifact, load_entry(a.manifest_entry))
    if err:
        die(err)
    print("OK: sha256 and signature valid")


def cmd_package(a):
    entry = load_entry(a.manifest_entry)
    if not entry.get("signature") or entry.get("sha256") != sha256_hex(a.artifact):
        die("sign the entry first (sign --write)")
    # Names read by AddOnPackage.kt.
    with zipfile.ZipFile(a.out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("plugins.json", json.dumps({"plugins": [entry]}, indent=2, ensure_ascii=False))
        z.write(a.artifact, "plugin.spp")
    print(f"wrote {a.out}")


def cmd_selftest(a):
    d = Path(a.fixture_dir)
    entry = load_entry(d / "manifest-entry.json")
    expected = (d / "expected-payload.txt").read_bytes()
    sha = sha256_hex(d / "artifact.bin")
    got = build_payload(entry, sha)
    if got != expected:
        die(f"payload differs from expected-payload.txt:\n{got!r}\n{expected!r}")
    err = check(load_public(str(d / "TEST_public_key.txt")), d / "artifact.bin", entry)
    if err:
        die(err)
    if PLUGIN_MANAGER_KT.is_file():
        src = PLUGIN_MANAGER_KT.read_text()
        m_id = re.search(r'PLUGIN_ID_SENTRY\s*=\s*"([^"]+)"', src)
        m_cls = re.search(r'SENTRY_ENTRY_CLASS\s*=\s*"([^"]+)"', src)
        if not (m_id and m_cls) or PINNED_ENTRY_CLASSES != {m_id.group(1): m_cls.group(1)}:
            die("PINNED_ENTRY_CLASSES drifted from PluginManager.kt")
        if f'"{MAGIC}"' not in (PLUGIN_MANAGER_KT.parent / "PluginSignatureVerifier.kt").read_text():
            die("payload magic drifted from PluginSignatureVerifier.kt")
    print("selftest OK")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("keygen"); p.add_argument("--out-dir", required=True); p.set_defaults(f=cmd_keygen)
    p = sub.add_parser("sign")
    p.add_argument("--key", help=f"PEM file (default: ${ENV_KEY} contents)")
    p.add_argument("--artifact", required=True); p.add_argument("--manifest-entry", required=True)
    p.add_argument("--write", action="store_true"); p.set_defaults(f=cmd_sign)
    p = sub.add_parser("verify")
    p.add_argument("--pubkey", required=True, help="Base64 key or file containing it")
    p.add_argument("--artifact", required=True); p.add_argument("--manifest-entry", required=True)
    p.set_defaults(f=cmd_verify)
    p = sub.add_parser("package")
    p.add_argument("--artifact", required=True); p.add_argument("--manifest-entry", required=True)
    p.add_argument("--out", required=True); p.set_defaults(f=cmd_package)
    p = sub.add_parser("selftest"); p.add_argument("--fixture-dir", default=str(DEFAULT_FIXTURE)); p.set_defaults(f=cmd_selftest)
    a = ap.parse_args()
    a.f(a)


if __name__ == "__main__":
    main()
