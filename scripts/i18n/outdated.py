#!/usr/bin/env python3
"""List translations that no longer say what the English says. Informational: always exits 0.

1. English reworded between BASE and HEAD while a translation kept its old text. When the meaning
   changed (above all for privacy or security), drop the old translation so English shows until it
   is translated again; when only the wording changed, leave it.
2. Translations this branch adds that were made from older English than BASE has now, which happens
   when a translation pull request has been open for a while.

Usage: python3 scripts/i18n/outdated.py --base REF [res_dir ...]
"""
import argparse
import os
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check_shrink import LOCALE_DIR, english_at, git_show, parse_entries  # noqa: E402

DEFAULT = ["manager/src/main/res", "core/ui/src/main/res"]


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True).stdout


def locales_at(ref, res):
    out = {}
    for path in git("ls-tree", "-r", "--name-only", ref, "--", res).split():
        folder = os.path.basename(os.path.dirname(path))
        if LOCALE_DIR.match(folder) and path.endswith(".xml"):
            machine = path.endswith("strings_machine_translated.xml")
            for k, v in parse_entries(git_show(ref, path))[1].items():
                out[(folder[7:], k)] = (v, machine)
    return out


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--base", required=True)
    p.add_argument("res", nargs="*", default=DEFAULT)
    a = p.parse_args()
    found = {}
    for res in a.res:
        cache = {}
        fork = git("merge-base", a.base, "HEAD^2" if git("rev-list", "--parents", "-1", "HEAD").count(" ") > 1 else "HEAD").strip()
        now, base, old = (english_at(r, res, cache) for r in ("HEAD", a.base, fork))
        before, after = locales_at(a.base, res), locales_at("HEAD", res)
        for (loc, key), (text, machine) in after.items():
            kept = before.get((loc, key), (None,))[0] == text
            source = base if kept else old
            if key in now and key in source and source[key] != now[key]:
                found.setdefault(key, []).append(loc + (" (machine)" if machine else ""))
    if not found:
        print("No outdated translations.")
        return
    print(f"### Translations that may be outdated ({len(found)} texts)\n")
    print("The English changed after these were translated. Drop the ones whose meaning changed.\n")
    for key, locs in sorted(found.items()):
        print(f"- `{key}`: {', '.join(sorted(locs))}")


if __name__ == "__main__":
    main()
