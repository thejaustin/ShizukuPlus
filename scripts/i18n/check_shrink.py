#!/usr/bin/env python3
"""Catch translations that silently disappear, e.g. a Crowdin download that overwrites a
language file with fewer strings than the repo has. Fails when a key that is translated at
HEAD (and still exists in English) is missing from the working tree. A key whose English
source changed since the base (or since that locale folder was last updated on base, which
covers Crowdin syncs where the English change already landed on master) is exempt.

Usage: python3 scripts/i18n/check_shrink.py [--base REF] [res_dir ...]   (exit 1 on problems)
--base compares against REF instead of HEAD (use it after a step that commits).
"""
import glob
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

TAGS = {"string", "plurals", "string-array", "integer-array", "array"}
LOCALE_DIR = re.compile(r"values-[a-z]{2,3}(-r[A-Z]{2})?$")


def _inner_xml(el):
    return (el.text or "") + "".join(ET.tostring(c, encoding="unicode") for c in el)


def parse_entries(xml_text):
    """Return (all_keys, translatable_values) across strings, plurals, and arrays."""
    root = ET.fromstring(xml_text)
    keys_out = set()
    vals_out = {}
    for el in root:
        if el.tag not in TAGS:
            continue
        name = el.get("name")
        if not name:
            continue
        keys_out.add(name)
        if el.get("translatable") == "false":
            continue
        if el.tag == "string":
            vals_out[name] = ("string", _inner_xml(el))
        elif el.tag == "plurals":
            items = tuple((c.get("quantity", ""), _inner_xml(c)) for c in el if c.tag == "item")
            vals_out[name] = ("plurals", items)
        else:
            items = tuple(_inner_xml(c) for c in el if c.tag == "item")
            vals_out[name] = (el.tag, items)
    return keys_out, vals_out


def git_show(ref, path):
    return subprocess.run(
        ["git", "show", f"{ref}:{path}"],
        capture_output=True,
        text=True,
        check=True,
    ).stdout


def english_at(ref, res, cache):
    if ref in cache:
        return cache[ref]
    tracked = subprocess.run(
        ["git", "ls-tree", "-r", "--name-only", ref, "--", f"{res}/values"],
        capture_output=True,
        text=True,
        check=True,
    ).stdout.split()
    vals = {}
    for path in tracked:
        if path.endswith(".xml") and os.path.basename(os.path.dirname(path)) == "values":
            _, parsed = parse_entries(git_show(ref, path))
            vals.update(parsed)
    cache[ref] = vals
    return vals


def last_locale_commits(base, res, dirs):
    """Map each locale dir in [dirs] to the latest commit on [base] that modified it."""
    remaining = set(dirs)
    out = {}
    proc = subprocess.run(
        ["git", "log", "--format=COMMIT:%H", "--name-only", "-n", "250", base, "--", res],
        capture_output=True,
        text=True,
    )
    if proc.returncode == 0:
        cur = None
        for line in proc.stdout.splitlines():
            if line.startswith("COMMIT:"):
                cur = line[7:].strip()
            elif cur and line.endswith(".xml"):
                d = os.path.dirname(line)
                if d in remaining:
                    out[d] = cur
                    remaining.remove(d)
                    if not remaining:
                        break
    for d in sorted(remaining):
        r = subprocess.run(
            ["git", "log", "-1", "--format=%H", base, "--", d],
            capture_output=True,
            text=True,
        )
        commit = r.stdout.strip() if r.returncode == 0 else ""
        out[d] = commit or base
    return out


def dropped_on_purpose():
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "dropped.txt")
    with open(path, encoding="utf-8") as f:
        return {line.strip() for line in f if line.strip() and not line.startswith("#")}


def check(res, base="HEAD"):
    english, now_text = set(), {}
    for f in glob.glob(os.path.join(res, "values", "*.xml")):
        keys_in_file, vals_in_file = parse_entries(open(f, encoding="utf-8").read())
        english |= set(vals_in_file.keys())
        now_text.update(vals_in_file)

    tracked = subprocess.run(
        ["git", "ls-tree", "-r", "--name-only", base, "--", res],
        capture_output=True,
        text=True,
        check=True,
    ).stdout.split()

    by_dir = {}
    for path in tracked:
        d = os.path.dirname(path)
        if path.endswith(".xml") and LOCALE_DIR.match(os.path.basename(d)):
            by_dir.setdefault(d, []).append(path)

    cache = {}
    base_text = english_at(base, res, cache)
    locale_commits = last_locale_commits(base, res, by_dir.keys())

    problems = []
    for d, paths in sorted(by_dir.items()):
        before = set()
        for p in paths:
            k, _ = parse_entries(git_show(base, p))
            before |= k
        now = set()
        for f in glob.glob(os.path.join(d, "*.xml")):
            k, _ = parse_entries(open(f, encoding="utf-8").read())
            now |= k

        locale_text = english_at(locale_commits[d], res, cache)
        reworded = {
            k for k, v in now_text.items()
            if (k in base_text and base_text[k] != v)
            or (k in locale_text and locale_text[k] != v)
        }

        lost = sorted((before - now) & english - reworded - dropped_on_purpose())
        if lost:
            problems.append(
                f"{d}: {len(lost)} translated strings would be lost "
                f"(e.g. {', '.join(lost[:5])})"
            )
    return problems


if __name__ == "__main__":
    argv, base = sys.argv[1:], "HEAD"
    if argv[:1] == ["--base"]:
        base, argv = argv[1], argv[2:]
    dirs = argv or ["manager/src/main/res", "core/ui/src/main/res"]
    found = [p for d in dirs if os.path.isdir(d) for p in check(d, base)]
    print("\n".join(found) if found else "no translations lost")
    sys.exit(1 if found else 0)
