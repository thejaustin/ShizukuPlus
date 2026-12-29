#!/usr/bin/env python3
"""Weekly list of what's new in the projects Shizuku+ builds on or shares code with.

Prints markdown: releases and commits from the last DAYS days, and whether the api submodule and the
sister apps are behind ShizukuPlus-API. Reads public data through `gh api`, changes nothing.
"""
import datetime
import json
import re
import subprocess
import sys

DAYS = int(sys.argv[1]) if len(sys.argv) > 1 else 7
UPSTREAM = [
    ("thedjchi/Shizuku", "the Shizuku fork this app is based on"),
    ("RikkaApps/Shizuku", "original Shizuku"),
    ("RikkaApps/Shizuku-API", "original API; fixes here often apply to our server too"),
    ("iamr0s/Dhizuku", "Dhizuku"),
    ("iamr0s/Dhizuku-API", "what Dhizuku apps call; our Dhizuku mode must keep answering it"),
    ("MuntashirAkon/libadb-android", "ADB pairing and connection"),
]
SISTERS = [
    ("thejaustin/ShizukuPlus-API", "our API"),
    ("thejaustin/AutoCat", "uses our API"),
    ("thejaustin/SuperShade", "uses our API"),
    ("thejaustin/hexodus", "uses our API"),
    ("qianyumeng0228/ShizukuX", "fork of Shizuku+"),
    ("frdminc/ShizukuTendCF", "security hardening we follow"),
    ("rushiranpise/Shizuku-Next", "reliability fork"),
    ("HmnDev-Tech/shevery", "fork with TV and multi-user fixes"),
    ("kerneldroid/Nightzuku", "Android 17 support"),
]
# Routine commits that never need a look here.
NOISE = re.compile(r"^(merge|bump|chore|ci|docs|style|update readme|new crowdin|translated using weblate|update dependencies|v?\d+(\.\d+)+$)", re.I)


def api(path):
    r = subprocess.run(["gh", "api", path], capture_output=True, text=True)
    if r.returncode:
        raise RuntimeError(r.stderr.strip().splitlines()[-1] if r.stderr.strip() else "request failed")
    return json.loads(r.stdout)


def text(s, limit=140):
    """One line of someone else's text: no mentions, issue links or markup."""
    s = re.sub(r"[`<>\[\]|]", "", s.strip().splitlines()[0] if s.strip() else "")
    s = re.sub(r"[@#](?=\w)", lambda m: m.group() + "\u200b", s)
    return s[:limit]


def section(repo, why, since):
    out = []
    for r in api(f"repos/{repo}/releases?per_page=10"):
        if (r.get("published_at") or "") >= since:
            out.append(f"- **Release [{text(r['tag_name'])}]({r['html_url']})**")
    commits = api(f"repos/{repo}/commits?since={since}&per_page=60")
    real = [c for c in commits if not NOISE.match(c["commit"]["message"])]
    out += [f"- {text(c['commit']['message'])} ([{c['sha'][:7]}]({c['html_url']}))" for c in real[:12]]
    if len(real) > 12:
        out.append(f"- and {len(real) - 12} more")
    return [f"### {repo}", f"_{why}_", "", *out, ""] if out else []


def pin():
    sha = api("repos/thejaustin/ShizukuPlus/contents/api")["sha"]
    c = api(f"repos/thejaustin/ShizukuPlus-API/compare/{sha}...master")
    if c["ahead_by"]:
        return [f"- The app is **{c['ahead_by']} commits behind** our API's master branch ({sha[:7]})."]
    return ["- The app has everything on our API's master branch."]


def main():
    since = (datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(days=DAYS)).strftime("%Y-%m-%dT%H:%M:%SZ")
    failed, body = [], []
    for title, repos in (("Upstream", UPSTREAM), ("Sister projects", SISTERS)):
        part = []
        for repo, why in repos:
            try:
                part += section(repo, why, since)
            except RuntimeError as e:
                failed.append(f"- {repo}: {text(str(e))}")
        body += [f"## {title}", "", *(part or ["Nothing new.", ""])]
    try:
        body += ["## API version", "", *pin(), ""]
    except RuntimeError as e:
        failed.append(f"- API version: {text(str(e))}")
    if failed:
        body += ["## Couldn't check", "", *failed, ""]
    print(f"Changes in the last {DAYS} days, up to {datetime.date.today()}. Library updates come as Dependabot pull requests.\n")
    print("\n".join(body))


if __name__ == "__main__":
    main()
