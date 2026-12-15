#!/usr/bin/env python3
"""Drives the real Android local-network prompt on an emulator (issue #727).

Run it from the repo root with one emulator attached and the debug APK built:

    python3 scripts/ci/android17_consent.py --apk PATH --mode target37 --out DIR

Modes:
  target37  an APK built with targetSdk 37 (scripts/ci/target-sdk-37.init.gradle). Android asks
            for ACCESS_LOCAL_NETWORK. Walks: prompt pending, Deny, explicit retry, Allow,
            authorized reconnect (no second prompt), then a denial Android will not repeat.
  target36  the shipping build (targetSdk 36). Verifies the implicit grant and starts Shizuku
            over paired wireless ADB on a fresh start, a reconnect, and after clearing app data.

Local-network consent is given or refused by tapping the system dialog. The target 36 fixture
uses a disposable emulator and the app's normal pairing-code auto-fill service to pair.

Writes DIR/results.json and per-phase logcat/screenshot/UI dumps. Exit 1 if a check fails; the
observations are recorded either way, because what this proves is what Android did.
"""

import argparse
import json
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PKG = "af.shizuku.plus.api"
ACTIVITY = f"{PKG}/af.shizuku.manager.adb.LocalNetworkConsentActivity"
PERM = "android.permission.ACCESS_LOCAL_NETWORK"
PAIRING_SERVICE = f"{PKG}/af.shizuku.manager.adb.AdbPairingAccessibilityService"
STARTER_ACTIVITY = f"{PKG}/af.shizuku.manager.starter.StarterActivity"
STARTER_EXTRA = "af.shizuku.manager.extra"
SERVER_PROCESS = "shizuku_plus_server"
BINDER_READY = "Shizuku service successfully started and binder ready"

results = {"checks": [], "observations": {}}
OUT = Path(".")


def adb(*args, timeout=120, check=True):
    r = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} -> {r.returncode}: {r.stderr.strip()[:300]}")
    return r


def shell(*args, **kw):
    return adb("shell", *args, **kw).stdout


def check(name, ok, detail=""):
    results["checks"].append({"name": name, "ok": bool(ok), "detail": detail})
    print(("PASS " if ok else "FAIL ") + name + (f"  [{detail}]" if detail else ""), flush=True)
    return ok


def observe(key, value):
    results["observations"][key] = value
    print(f"OBSERVE {key} = {value}", flush=True)


def identity():
    props = {
        "release": "ro.build.version.release",
        "sdk": "ro.build.version.sdk",
        "sdk_full": "ro.build.version.sdk_full",
        "codename": "ro.build.version.codename",
        "fingerprint": "ro.build.fingerprint",
        "abi": "ro.product.cpu.abi",
        "model": "ro.product.model",
        "qemu": "ro.kernel.qemu",
    }
    for k, p in props.items():
        observe(f"device.{k}", shell("getprop", p).strip())
    dump = shell("dumpsys", "package", PKG)
    m = re.search(r"targetSdk=(\d+)", dump)
    observe("app.targetSdk", m.group(1) if m else "?")
    m = re.search(r"versionName=(\S+)", dump)
    observe("app.versionName", m.group(1) if m else "?")


def perm_state():
    """(granted, line) for ACCESS_LOCAL_NETWORK, from the package dump."""
    dump = shell("dumpsys", "package", PKG)
    lines = [l.strip() for l in dump.splitlines() if PERM in l and "granted=" in l]
    if not lines:
        return None, "(permission not listed)"
    return any("granted=true" in l for l in lines), lines[-1]


def ui_nodes():
    for _ in range(4):
        r = adb("shell", "uiautomator", "dump", "/sdcard/ui.xml", check=False, timeout=60)
        if r.returncode == 0 and "ERROR" not in r.stdout:
            xml = adb("exec-out", "cat", "/sdcard/ui.xml", check=False).stdout
            try:
                root = ET.fromstring(xml)
            except ET.ParseError:
                time.sleep(1)
                continue
            nodes = []
            for n in root.iter("node"):
                b = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
                if not b:
                    continue
                x1, y1, x2, y2 = map(int, b.groups())
                nodes.append(
                    {
                        "id": n.get("resource-id", ""),
                        "text": n.get("text", ""),
                        "pkg": n.get("package", ""),
                        "center": ((x1 + x2) // 2, (y1 + y2) // 2),
                    }
                )
            return nodes, xml
        time.sleep(1)
    return [], ""


def find_button(nodes, kind):
    ids = {
        "allow": ("permission_allow_button", "permission_allow_foreground_only_button"),
        "deny": ("permission_deny_button", "permission_deny_and_dont_ask_again_button"),
    }[kind]
    for want in ids:
        for n in nodes:
            if n["id"].endswith(want):
                return n
    pattern = r"^allow$" if kind == "allow" else r"^don.?t allow$|^deny$"
    for n in nodes:
        if re.match(pattern, n["text"].strip(), re.I) and "permissioncontroller" in n["pkg"] + n["id"]:
            return n
    return None


def wait_dialog(phase, timeout=45):
    """The system prompt's buttons, or None. Saves the screenshot and UI tree it saw."""
    end = time.time() + timeout
    while time.time() < end:
        nodes, xml = ui_nodes()
        if find_button(nodes, "allow") or find_button(nodes, "deny"):
            (OUT / f"{phase}-ui.xml").write_text(xml)
            (OUT / f"{phase}.png").write_bytes(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
            texts = [n["text"] for n in nodes if n["text"]]
            observe(f"{phase}.dialog_text", texts[:12])
            return nodes
        time.sleep(1.5)
    nodes, xml = ui_nodes()
    (OUT / f"{phase}-nodialog-ui.xml").write_text(xml)
    return None


def tap(node):
    x, y = node["center"]
    shell("input", "tap", str(x), str(y))


def logcat_start():
    adb("logcat", "-c", check=False)


def logcat_get(phase):
    text = adb("logcat", "-d", "-v", "time", check=False, timeout=60).stdout
    # AOSP logs the one-time code when it updates the pairing dialog.
    text = re.sub(r"(?im)(updateUIPairCode:\s*)\d+", r"\1[redacted]", text)
    (OUT / f"{phase}-logcat.txt").write_text(text)
    return text


def start_consent():
    adb("shell", "am", "start", "-n", ACTIVITY, check=False)


def settle(seconds=4):
    time.sleep(seconds)


def poll(read, timeout, interval=2):
    deadline = time.monotonic() + timeout
    while True:
        value = read()
        if value or time.monotonic() >= deadline:
            return value
        time.sleep(interval)


def background_start():
    """The notification's "Attempt now": a worker start, which cannot show a prompt itself."""
    adb("shell", "am", "start", "-n", f"{PKG}/af.shizuku.manager.receiver.NotifAttemptActivity", check=False)


def phase_target37():
    logcat_start()
    granted, line = perm_state()
    observe("install.permission", line)
    check("target 37 install: permission is not pre-granted", granted is not True, line)

    # 0. A background start with the permission missing: no prompt can come from a worker, so it
    # must stop at a card, start no discovery, and not retry on its own.
    logcat_start()
    background_start()
    settle(30)
    log = logcat_get("0-background")
    check(
        "background start: stops at the consent card",
        re.search(r"LocalNetworkConsent.*card: denied=false permanent=false", log) is not None,
    )
    check("background start: no discovery started", "onDiscoveryStarted" not in log)
    check("background start: not retried", log.count("waiting for the user to allow local network access") == 1)

    # 1. Pending: the prompt is up and nothing has started behind it.
    start_consent()
    nodes = wait_dialog("1-pending")
    check("system prompt appears for ACCESS_LOCAL_NETWORK", nodes is not None)
    if nodes is None:
        logcat_get("1-pending")
        return
    acts = shell("dumpsys", "activity", "activities")
    check("consent activity is waiting behind the prompt", "LocalNetworkConsentActivity" in acts)
    log = logcat_get("1-pending")
    check("pending: no discovery started", "onDiscoveryStarted" not in log)

    # 2. Deny: stays stopped, says so.
    logcat_start()
    time.sleep(1.5)
    tap(find_button(nodes, "deny"))
    settle()
    granted, line = perm_state()
    observe("after_deny.permission", line)
    log = logcat_get("2-deny")
    check("deny leaves the permission refused", granted is False, line)
    check("deny: the app saw the refusal", "granted=false" in log)
    check("deny: the card was posted", re.search(r"LocalNetworkConsent.*card", log) is not None)
    check("deny: discovery stays stopped", "onDiscoveryStarted" not in log)

    # 3. Explicit retry (the card's Allow fires this same activity): the prompt comes back; Allow.
    logcat_start()
    start_consent()
    nodes = wait_dialog("3-retry")
    check("retry: Android asks again after one denial", nodes is not None)
    if nodes is not None:
        # Allow once failed on CI with the prompt on screen (13/20, then 20/20 on the same head). A tap
        # on a prompt still animating in may be dropped: let it settle, tap again while it shows.
        for attempt in range(3):
            time.sleep(1.5)
            tap(find_button(nodes, "allow"))
            settle(6)
            granted, line = perm_state()
            if granted:
                break
            again = wait_dialog(f"3-retry-again-{attempt}", timeout=6)
            if again is None:
                break
            nodes = again
    granted, line = perm_state()
    observe("after_allow.permission", line)
    check("allow grants the permission", granted is True, line)
    log = logcat_get("3-retry")
    check("allow: the app saw the grant", "granted=true" in log)
    deadline = time.time() + 60
    while time.time() < deadline and "onDiscoveryStarted" not in log:
        time.sleep(3)
        log = logcat_get("3-retry")
    check("allow: the explicit start reaches discovery", "onDiscoveryStarted" in log)
    check("allow: not blocked by Local Network Protection", "EPERM" not in log and "network blocked" not in log.lower())

    # 4. Authorized reconnect: no second prompt, discovery runs again.
    adb("shell", "am", "force-stop", PKG, check=False)
    logcat_start()
    start_consent()
    nodes = wait_dialog("4-reconnect", timeout=10)
    check("authorized reconnect: no second prompt", nodes is None)
    settle(8)
    log = logcat_get("4-reconnect")
    check("authorized reconnect: discovery starts again", "onDiscoveryStarted" in log)

    # 5. A denial Android will not repeat: the card must lead to App info.
    adb("shell", "pm", "revoke", PKG, PERM, check=False)  # test setup, not consent
    adb("shell", "pm", "clear-permission-flags", PKG, PERM, "user-set", "user-fixed", check=False)
    prompts = 0
    for i in range(4):
        logcat_start()
        start_consent()
        nodes = wait_dialog(f"5-permanent-{i}", timeout=12)
        if nodes is None:
            break
        prompts += 1
        tap(find_button(nodes, "deny"))
        settle()
    observe("permanent.prompts_before_android_stops_asking", prompts)
    settle(3)
    log = logcat_get("5-permanent")
    check("android stops showing the prompt after repeated denial", prompts < 4, f"prompts={prompts}")
    check(
        "permanent denial: the card leads to App info",
        re.search(r"LocalNetworkConsent.*card.*permanent=true", log) is not None,
    )


def nsd_outcome(log):
    """What NsdManager said to the app's discovery, from its own AdbMdns log lines."""
    if "onDiscoveryStarted" in log:
        return "started"
    m = re.search(r"onStartDiscoveryFailed: \S+, (\d+)", log)
    if m:
        return "failed:" + m.group(1)
    return "no-discovery-attempt"


def require_emulator():
    serial = adb("get-serialno").stdout.strip()
    if not re.fullmatch(r"emulator-\d+", serial) or shell("getprop", "ro.kernel.qemu").strip() != "1":
        raise RuntimeError("consent test requires a disposable Android emulator")


def tls_port():
    # On API 37 adbd can report its TLS port to the framework without a system property.
    # Port 5555 is the emulator bridge. Android allocates a separate ephemeral TLS port.
    ports = {
        int(port)
        for line in shell("ss", "-ltnp").splitlines()
        if '"adbd"' in line
        for port in re.findall(r":(\d+)\s+\S+\s+users:", line)
        if 1 <= int(port) <= 65535 and port != "5555"
    }
    if len(ports) > 1:
        raise RuntimeError("fixture: more than one adbd TCP listener")
    return next(iter(ports), None)


def enable_wireless_debugging(previous_port=None):
    shell("settings", "put", "global", "adb_wifi_enabled", "1")
    last_ui = ""

    def ready():
        nonlocal last_ui
        port = tls_port()
        enabled = shell("settings", "get", "global", "adb_wifi_enabled").strip()
        if enabled == "1" and port and port != previous_port:
            return port
        nodes, last_ui = ui_nodes()
        trust = [n for n in nodes if n["pkg"] == "com.android.systemui"]
        remember = next((n for n in trust if n["text"].lower() == "always allow on this network"), None)
        allow = next((n for n in trust if n["text"].lower() == "allow"), None)
        if remember and allow:
            tap(remember)
            tap(allow)
        return None

    port = poll(ready, timeout=30)
    if not port:
        (OUT / "wireless-debugging-enable-ui.xml").write_text(last_ui)
        logcat_get("wireless-debugging-enable")
        raise RuntimeError("fixture: wireless debugging did not publish a TLS listener")
    return port


def settings_row(pattern, *, scroll=False):
    """Find an English Settings label in the CI AVD, scrolling only in Developer options."""
    if scroll:
        size = re.findall(r"(\d+)x(\d+)", shell("wm", "size"))
        width, height = map(int, size[-1])
    for _ in range(14 if scroll else 5):
        nodes, _ = ui_nodes()
        for node in nodes:
            if node["pkg"] == "com.android.settings" and re.fullmatch(pattern, node["text"], re.I):
                return node
        if scroll:
            shell("input", "swipe", str(width // 2), str(height * 3 // 4),
                  str(width // 2), str(height // 3), "350")
        time.sleep(1)
    raise RuntimeError(f"fixture: Settings row did not appear: {pattern}")


def server_pids():
    result = adb("shell", "pidof", SERVER_PROCESS, check=False)
    return result.stdout.split() if result.returncode == 0 else []


def pair_app(phase):
    """Let Shizuku read Android's pairing dialog and authenticate with adbd."""
    shell("settings", "put", "global", "development_settings_enabled", "1")
    port = enable_wireless_debugging()
    observe(f"{phase}.tls_port", port)
    previous_services = shell("settings", "get", "secure", "enabled_accessibility_services").strip()
    previous_enabled = shell("settings", "get", "secure", "accessibility_enabled").strip()
    services = [] if previous_services in ("", "null") else previous_services.split(":")
    logcat_start()
    try:
        # A freshly cleared package is stopped. Bring it up before requesting the binding.
        shell("am", "start", "-W", "-n", f"{PKG}/af.shizuku.manager.MainActivity")
        # The first pairing leaves Wireless debugging on the Settings task's back stack.
        shell("am", "force-stop", "com.android.settings")
        shell("am", "start", "-W", "-a", "android.settings.APPLICATION_DEVELOPMENT_SETTINGS")
        tap(settings_row(r"Wireless debugging", scroll=True))
        pair = settings_row(r"Pair (?:device with|using) pairing code")
        # UIAutomator suspends the app's accessibility service during UI dumps.
        # Capture the row first, then wait for the pairing result without further dumps.
        shell("settings", "put", "secure", "enabled_accessibility_services",
              ":".join(dict.fromkeys([*services, PAIRING_SERVICE])))
        shell("settings", "put", "secure", "accessibility_enabled", "1")
        tap(pair)
        if not poll(lambda: re.search(r"AdbPairingThread\s*\(\s*\d+\): Pairing succeeded",
                                      logcat_get(phase)), timeout=60):
            raise RuntimeError("fixture: Android did not report a successful Shizuku pairing")
    finally:
        logcat_get(phase)
        for name, previous in (("enabled_accessibility_services", previous_services),
                               ("accessibility_enabled", previous_enabled)):
            if previous in ("", "null"):
                shell("settings", "delete", "secure", name)
            else:
                shell("settings", "put", "secure", name, previous)
    return port


def stop_server():
    shell("am", "force-stop", PKG)
    pids = server_pids()
    if pids:
        if not all(re.fullmatch(r"[1-9]\d*", pid) for pid in pids):
            raise RuntimeError("fixture: invalid Shizuku PID")
        shell("kill", "-KILL", *pids)
    if not poll(lambda: not server_pids(), timeout=10):
        raise RuntimeError("fixture: Shizuku from the previous start is still running")


def rotate_tls_port(previous_port):
    # Establishing trust saves the port. Rotate it so the fresh-start checks
    # exercise NSD rather than authenticating straight to that saved endpoint.
    shell("settings", "put", "global", "adb_wifi_enabled", "0")
    if not poll(lambda: tls_port() is None, timeout=20):
        raise RuntimeError("fixture: previous wireless ADB listener did not stop")
    return enable_wireless_debugging(previous_port)


def establish_tls_trust(phase, port):
    """Use the app's interactive starter once, as users do before unattended starts."""
    stop_server()
    logcat_start()
    # The emulator's root test driver uses the same private entry point as a Home Start tap.
    # If the app asks to record the key, confirm through its dialog.
    shell("am", "start", "-W", "-n", STARTER_ACTIVITY,
          "--ei", f"{STARTER_EXTRA}.PORT", str(port),
          "--ez", f"{STARTER_EXTRA}.USER_GESTURE", "true")

    def started():
        if server_pids():
            return True
        nodes, _ = ui_nodes()
        for node in nodes:
            if node["pkg"] == PKG and node["text"].lower() == "use new key":
                tap(node)
                break
        return False

    if not poll(started, timeout=45):
        logcat_get(phase)
        raise RuntimeError("fixture: interactive wireless ADB start did not establish trust")
    logcat_get(phase)
    stop_server()


def legacy_start(phase, *, discover):
    granted, line = perm_state()
    check(f"{phase}: Android grants local network access implicitly", granted is True, line)
    logcat_start()
    start_consent()
    nodes = wait_dialog(phase, timeout=10)
    check(f"{phase}: no local network prompt is shown", nodes is None)
    poll(lambda: BINDER_READY in logcat_get(phase), timeout=100, interval=4)
    log = logcat_get(phase)
    if discover:
        nsd = nsd_outcome(log)
        check(f"{phase}: discovery starts without a permission error",
              nsd == "started" and "onStartDiscoveryFailed" not in log, nsd)
        check(f"{phase}: wireless ADB is advertised and found",
              "onServiceFound:" in log and "resolved port" in log)
    check(f"{phase}: Shizuku reaches binder ready", BINDER_READY in log and bool(server_pids()))


def phase_target36():
    shell("svc", "wifi", "enable")
    if not poll(lambda: "wifi is connected to" in shell("cmd", "wifi", "status").lower(), timeout=30):
        raise RuntimeError("fixture: emulator Wi-Fi did not connect")
    previous_port = pair_app("target36.pair_fresh")
    establish_tls_trust("target36.trust_fresh", previous_port)
    observe("target36.fresh.tls_port", rotate_tls_port(previous_port))
    legacy_start("target36.fresh", discover=True)

    stop_server()
    legacy_start("target36.reconnect", discover=False)

    stop_server()
    shell("pm", "clear", PKG)
    previous_port = pair_app("target36.pair_after_clear")
    establish_tls_trust("target36.trust_after_clear", previous_port)
    observe("target36.after_clear.tls_port", rotate_tls_port(previous_port))
    legacy_start("target36.after_clear", discover=True)


def main():
    global OUT
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", required=True)
    ap.add_argument("--mode", choices=["target37", "target36"], required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    OUT = Path(a.out)
    OUT.mkdir(parents=True, exist_ok=True)

    adb("wait-for-device")
    require_emulator()
    adb("root")
    adb("wait-for-device")
    require_emulator()
    if shell("id", "-u").strip() != "0":
        raise RuntimeError("consent test requires root on the disposable emulator")
    adb("uninstall", PKG, check=False)
    adb("install", "-r", a.apk, timeout=300)
    identity()
    try:
        {"target37": phase_target37, "target36": phase_target36}[a.mode]()
    except Exception as e:  # keep the evidence gathered so far
        check("script ran to the end", False, repr(e)[:300])
    (OUT / "results.json").write_text(json.dumps(results, indent=2))
    failed = [c for c in results["checks"] if not c["ok"]]
    print(f"\n{len(results['checks']) - len(failed)} passed, {len(failed)} failed")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
