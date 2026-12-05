#!/usr/bin/env python3
"""Drives the real Android local-network prompt on an emulator (issue #727).

Run it from the repo root with one emulator attached and the debug APK built:

    python3 scripts/ci/android17_consent.py --apk PATH --mode target37 --out DIR

Modes:
  target37  an APK built with targetSdk 37 (scripts/ci/target-sdk-37.init.gradle). Android asks
            for ACCESS_LOCAL_NETWORK. Walks: prompt pending, Deny, explicit retry, Allow,
            authorized reconnect (no second prompt), then a denial Android will not repeat.
  target36  the shipping build (targetSdk 36). Records what Android does for a legacy app: the
            documented implicit grant, and whether a start then needs any prompt at all.

The consent is given or refused by tapping the system dialog, as a user would. `adb root` and
`pm revoke` are test setup only (resetting state between phases); they grant nothing.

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
    (OUT / f"{phase}-logcat.txt").write_text(text)
    return text


def start_consent():
    adb("shell", "am", "start", "-n", ACTIVITY, check=False)


def settle(seconds=4):
    time.sleep(seconds)


def wait_for(phase, needle, seconds=75):
    """The logcat so far, once `needle` appears or the time is up."""
    end = time.time() + seconds
    log = logcat_get(phase)
    while needle not in log and time.time() < end:
        time.sleep(4)
        log = logcat_get(phase)
    return log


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


def start_and_wait(phase):
    """A fresh process, one background start, then the log once the worker is done."""
    adb("shell", "am", "force-stop", PKG, check=False)
    logcat_start()
    background_start()
    log = wait_for(phase, "class=af.shizuku.manager.worker.AdbStartWorker", seconds=75)
    return log


def phase_target36():
    logcat_start()
    granted, line = perm_state()
    observe("install.permission", line)
    observe("install.permission_dump_granted", granted)
    start_consent()
    nodes = wait_dialog("1-legacy", timeout=10)
    check("target 36: no prompt is shown", nodes is None)
    log = wait_for("1-legacy", "class=af.shizuku.manager.worker.AdbStartWorker", seconds=75)
    check("target 36: the start is not held up for consent", "card:" not in log and "AdbStartWorker" in log)
    check("target 36: the start completes", "Shizuku service successfully started" in log)
    observe("target36.nsd_default", nsd_outcome(log))

    # Control, test-state only. The worker remembers the loopback port after a first start and skips
    # discovery from then on, so each leg starts from `pm clear` (which also drops runtime grants).
    adb("shell", "pm", "clear", PKG, check=False)
    r = adb("shell", "pm", "grant", PKG, PERM, check=False)
    observe("grant.result", (r.stdout + r.stderr).strip()[:200] or "ok")
    granted, line = perm_state()
    observe("after_grant.permission", line)
    log = start_and_wait("2-after-grant")
    check("target 36: a start with the permission granted completes", "Shizuku service successfully started" in log)
    observe("target36.nsd_after_grant", nsd_outcome(log))

    adb("shell", "pm", "clear", PKG, check=False)
    granted, line = perm_state()
    observe("after_clear.permission", line)
    log = start_and_wait("3-after-clear")
    check("target 36: a second start with the permission refused is not held up for consent", "card:" not in log and "AdbStartWorker" in log)
    check("target 36: that start completes", "Shizuku service successfully started" in log)
    observe("target36.nsd_after_clear", nsd_outcome(log))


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
    adb("root", check=False)
    adb("wait-for-device")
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
