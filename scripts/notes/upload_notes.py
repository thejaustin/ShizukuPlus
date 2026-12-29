#!/usr/bin/env python3
"""Publish the release notes written by apply_notes.py.

    upload_notes.py OWNER/REPO BACKUP.json OUT/ [TAG ...]

Only the body changes. A release whose live body is neither the backed-up one nor the new one was
edited since, so it is skipped and reported. Safe to stop and run again.
"""
import json
import os
import subprocess
import sys
import time


def gh(*args, data=None):
    p = subprocess.run(["gh", "api", *args], input=data, capture_output=True, text=True)
    if p.returncode:
        raise RuntimeError(p.stderr.strip()[:300])
    return json.loads(p.stdout)


def norm(body):
    return (body or "").replace("\r", "").strip()


def main():
    repo, backup, out, only = sys.argv[1], sys.argv[2], sys.argv[3], set(sys.argv[4:])
    with open(backup, encoding="utf-8") as f:
        releases = [r for r in json.load(f) if not r["draft"]]
    done = same = 0
    skipped = []
    for r in releases:
        tag, path = r["tag_name"], os.path.join(out, r["tag_name"] + ".md")
        if (only and tag not in only) or not os.path.exists(path):
            continue
        with open(path, encoding="utf-8") as f:
            new = f.read()
        url = f"repos/{repo}/releases/{r['id']}"
        try:
            live = norm(gh(url)["body"])
            if live == norm(new):
                same += 1
                continue
            if live != norm(r["body"]):
                skipped.append(tag + " (edited since the backup)")
                continue
            got = gh("-X", "PATCH", url, "--input", "-", data=json.dumps({"body": new}))
            if norm(got["body"]) != norm(new):
                skipped.append(tag + " (GitHub stored something else)")
                continue
            done += 1
        except RuntimeError as e:
            skipped.append(f"{tag} ({e})")
        time.sleep(1)  # GitHub's limit for writes is about 80 a minute
    print(f"updated {done}, already right {same}, skipped {len(skipped)}")
    for s in skipped:
        print("  " + s)


if __name__ == "__main__":
    main()
