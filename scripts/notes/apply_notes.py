#!/usr/bin/env python3
"""Apply the short wording in rewrites.txt and backfill.txt.

    apply_notes.py changelog                rewrite CHANGELOG.md and scripts/ci/changelog_rewrites.txt
    apply_notes.py releases IN.json OUT/    write the new body of every release that changes to OUT/<tag>.md

IN.json is `gh api --paginate "repos/OWNER/REPO/releases?per_page=100"`. Nothing is published here:
review OUT/, then `gh release edit TAG --notes-file OUT/TAG.md`. Running it again changes nothing.
"""
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
CI_REWRITES = os.path.join(ROOT, "scripts/ci/changelog_rewrites.txt")
ENTRY = re.compile(r"^(\s*[-*•] )\*\*(.+?)\*\*(.*)$")
ISSUE = re.compile(r"\[#\d+\]\([^)]*\)")
THANKS = re.compile(r"thanks (?:to )?(@[\w-]+(?:(?:, | and |, and )@[\w-]+)*)")
SECTIONS = {
    "F": "### ✨ Features",
    "S": "### 🔒 Security & Privacy",
    "X": "### 🛠 Fixes & Improvements",
    "U": "### 🎨 Look & Feel",
}
MAINTENANCE = "- **Maintenance build** — Behind-the-scenes upkeep, nothing new to learn."
RECENT = "## 📦 Recent Releases"
FIRST_NEW = 2551  # the last stable release; older notes are left as they were


def rows(name):
    with open(os.path.join(HERE, name), encoding="utf-8") as f:
        return [l.rstrip("\n") for l in f if l.strip() and not l.startswith("#")]


def load_rewrites():
    return {old: (new, desc) for old, new, desc in (l.split("|") for l in rows("rewrites.txt"))}


def load_backfill():
    out, tag = {}, None
    for l in rows("backfill.txt"):
        if l.startswith("@"):
            tag = l[1:].strip()
            out[tag] = []
        else:
            out[tag].append(tuple(l.split("|")))
    return out


def rewrite_line(line, table):
    m = ENTRY.match(line)
    if not m or m.group(2).strip() not in table:
        return line
    new, desc = table[m.group(2).strip()]
    # Issue links and credits always survive a rewording.
    refs = list(dict.fromkeys(ISSUE.findall(m.group(3))))
    people = list(dict.fromkeys(p for g in THANKS.findall(m.group(3)) for p in re.findall(r"@[\w-]+", g)))
    if people:
        refs.append("thanks " + " and ".join(people))
    return f"{m.group(1)}**{new}** — {desc}" + (f" ({', '.join(refs)})" if refs else "")


def rewrite_text(text, table):
    """Reword every known entry; entries that end up the same within one text are listed once."""
    out, seen = [], set()
    for line in text.split("\n"):
        new = rewrite_line(line, table)
        if new != line:
            title = ENTRY.match(new).group(2)
            if title in seen:
                continue
            seen.add(title)
        out.append(new)
    return "\n".join(out)


def do_changelog(table):
    path = os.path.join(ROOT, "CHANGELOG.md")
    with open(path, encoding="utf-8") as f:
        text = f.read()
    parts = re.split(r"(?m)^(?=## )", text)
    with open(path, "w", encoding="utf-8") as f:
        f.write("".join(rewrite_text(p, table) for p in parts))
    with open(CI_REWRITES, encoding="utf-8") as f:
        have = f.read()
    add = [f"{new} <= {old}" for old, (new, _) in table.items() if new != old]
    add = [l for l in add if l + "\n" not in have]
    if add:
        with open(CI_REWRITES, "a", encoding="utf-8") as f:
            f.write("\n".join(add) + "\n")


def section(changelog, heading):
    body = changelog.split(heading, 1)[1]
    return re.split(r"(?m)^## |^---$", body.split("\n", 1)[1])[0].strip()


def whats_new(entries):
    if not entries:
        return SECTIONS["X"] + "\n" + MAINTENANCE
    out = []
    for key, head in SECTIONS.items():
        mine = [f"- **{t}** — {d}" for k, t, d in entries if k == key]
        if mine:
            out.append(head + "\n" + "\n".join(mine))
    return "\n\n".join(out)


def backfilled(tag, main, notes):
    """Put written notes first and fold the commit list away, as CI does for new releases."""
    main = re.sub(r"^# .*\n", "", main.lstrip())
    tail_at = re.search(r"(?m)^(Thanks to @|_\d+ distinct GitHub)", main)
    commits, tail = (main[: tail_at.start()], main[tail_at.start():]) if tail_at else (main, "")
    return (
        f"# {tag}\n\n## What's new\n\n{notes}\n\n"
        + (f"<details><summary>All commits in this release</summary>\n\n{commits.strip()}\n\n</details>\n\n" if commits.strip() else "")
        + (tail.strip() + "\n\n" if tail.strip() else "")
    )


def highlight(main):
    """The release table's one-liner: the first entry's title and how many more there are."""
    titles = [m.group(2) for m in map(ENTRY.match, main.split("<details>")[0].split("\n")) if m]
    if not titles:
        return None
    return titles[0] + (f" (+{len(titles) - 1} more)" if len(titles) > 1 else "")


def do_releases(table, src, out_dir):
    backfill = load_backfill()
    with open(src, encoding="utf-8") as f:
        releases = [r for r in json.load(f) if not r["draft"]]
    with open(os.path.join(ROOT, "CHANGELOG.md"), encoding="utf-8") as f:
        backfill_text = {"13.7.0.r3068": section(f.read(), "## [v13.7.0-p1")}
    backfill_text.update({t: whats_new(e) for t, e in backfill.items()})

    new_main, rest, titles = {}, {}, {}
    for r in releases:
        tag, body = r["tag_name"], (r["body"] or "").replace("\r", "")
        rev = re.search(r"r(\d+)", tag)
        if not rev or int(rev.group(1)) <= FIRST_NEW:
            continue
        main, sep, recent = body.partition(RECENT)
        if tag in backfill_text and "## What's new" not in main:
            main = backfilled(tag, main, backfill_text[tag])
        else:
            main = rewrite_text(main, table)
        new_main[tag], rest[tag] = main, sep + recent
        titles[tag] = highlight(main)

    os.makedirs(out_dir, exist_ok=True)
    originals = {r["tag_name"]: (r["body"] or "").replace("\r", "") for r in releases}
    # Titles this long are never ordinary words, so they are safe to replace inside a sentence.
    long_titles = sorted((o for o in table if len(o) > 20), key=len, reverse=True)
    changed = 0
    for tag, main in new_main.items():
        lines = []
        for line in rest[tag].split("\n"):
            row = re.match(r"^(\| \[([^\]]+)\]\([^)]*\)[^|]*\| )(.*)( \|)$", line)
            if row and titles.get(row.group(2)):
                line = row.group(1) + titles[row.group(2)] + row.group(4)
            elif line.startswith("> "):
                for old in long_titles:
                    line = line.replace(old, table[old][0])
            lines.append(line)
        body = main + "\n".join(lines)
        if body != originals[tag]:
            changed += 1
            with open(os.path.join(out_dir, tag + ".md"), "w", encoding="utf-8") as f:
                f.write(body)
    print(f"{changed} of {len(new_main)} releases change")


def main():
    table = load_rewrites()
    if sys.argv[1:] == ["changelog"]:
        do_changelog(table)
    elif len(sys.argv) == 4 and sys.argv[1] == "releases":
        do_releases(table, sys.argv[2], sys.argv[3])
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
