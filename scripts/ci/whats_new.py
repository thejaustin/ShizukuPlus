#!/usr/bin/env python3
"""User-facing release notes from CHANGELOG.md.

The CHANGELOG entries a release added ("- **Title** — text") are written for users; commit
subjects aren't. This prints those entries, grouped under the CHANGELOG section they sit in.

    whats_new.py FROM TO            grouped entries added between two refs (markdown)
    whats_new.py FROM TO --title    one line for the release table: the first entry's title

FROM may be empty (first release): then every entry in TO's CHANGELOG counts as new.
Prints nothing when the release added no entries, so callers can fall back to commits.
"""
import os
import re
import subprocess
import sys

ENTRY = re.compile(r"^- \*\*(.+?)\*\*")


def git(*args):
    return subprocess.run(["git", *args], capture_output=True, text=True).stdout


def load_rewordings():
    """Read changelog_rewrites.txt: entries that were reworded, not added.

    "New title <= Old title" is new only to a release whose previous one had neither wording, so a
    stable release spanning months still lists it. A bare "Title" is never listed as new.
    """
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "changelog_rewrites.txt")
    never, earlier = set(), {}
    try:
        with open(path, encoding="utf-8") as f:
            for l in (l.strip() for l in f):
                if not l or l.startswith("#"):
                    continue
                new, sep, old = l.partition(" <= ")
                if sep:
                    earlier.setdefault(new, set()).add(old)
                else:
                    never.add(l)
    except OSError:
        pass
    return never, earlier


NEVER_NEW, EARLIER_TITLES = load_rewordings()


def title_of(line):
    m = ENTRY.match(line)
    return m.group(1) if m else line


def added_entries(frm, to):
    if frm:
        diff = git("diff", frm, to, "--", "CHANGELOG.md")
        # A moved entry shows as removed + added; only titles FROM didn't have are new.
        before = {title_of(l) for l in git("show", f"{frm}:CHANGELOG.md").splitlines() if l.startswith("- **")}
        return [
            l[1:] for l in diff.splitlines()
            if l.startswith("+- **")
            and title_of(l[1:]) not in before
            and not EARLIER_TITLES.get(title_of(l[1:]), set()) & before
        ]
    return [l for l in git("show", f"{to}:CHANGELOG.md").splitlines() if l.startswith("- **")]


def section_of(changelog_lines):
    """Map each entry line to the ### section it's under, first occurrence wins."""
    sections, current = {}, None
    for line in changelog_lines:
        if line.startswith("## "):
            current = None
        elif line.startswith("### "):
            current = line[4:].strip()
        elif line.startswith("- **") and line not in sections:
            sections[line] = current
    return sections


# CHANGELOG sections were named differently over time ("Bug Fixes", "Fixes & Improvements"...).
# Notes spanning several releases fold them into one heading each, in this order.
CANONICAL = [
    ("✨ Features", ("feature", "highlight", "what's new", "added")),
    ("🔒 Security & Privacy", ("security", "privacy")),
    ("🛠 Fixes & Improvements", ("fix", "bug", "crash")),
    ("🎨 Look & Feel", ("look", "appearance", "visual", " ui")),
]


def canonical(section):
    low = " " + (section or "").lower()
    for i, (name, words) in enumerate(CANONICAL):
        if any(w in low for w in words):
            return i, name
    return len(CANONICAL), section or "Changes"


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    frm, to = sys.argv[1], sys.argv[2]
    entries = [
        e for e in added_entries(frm, to)
        if title_of(e) not in NEVER_NEW and not re.search(r"\breadme(\.md)?\b", e, re.IGNORECASE)
    ]
    if not entries:
        return
    sections = section_of(git("show", f"{to}:CHANGELOG.md").splitlines())
    grouped, rank = {}, {}
    for e in entries:
        r, name = canonical(sections.get(e))
        grouped.setdefault(name, []).append(e)
        rank.setdefault(name, r)
    # The four main headings first, then the rest in CHANGELOG order (sorted() is stable).
    order = sorted(grouped, key=lambda s: rank[s])

    if "--title" in sys.argv:
        m = ENTRY.match(grouped[order[0]][0])
        title = m.group(1) if m else grouped[order[0]][0]
        more = len(entries) - 1
        print(title + (f" (+{more} more)" if more > 0 else ""))
        return

    for s in order:
        print(f"### {s}")
        print("\n".join(grouped[s]))
        print()


if __name__ == "__main__":
    main()
