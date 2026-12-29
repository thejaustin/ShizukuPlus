#!/usr/bin/env python3
"""List what a release would leave out of its notes. Informational: it never fails a build.

    check_coverage.py BASE [HEAD]      e.g. check_coverage.py 13.7.0.r3607

Release notes and the app's What's New come only from CHANGELOG.md, so anything missing there is
missing everywhere. This prints, as Markdown:

1. settings that left Experimental since BASE and have no "out of Experimental" entry;
2. issues that fix/feat/perf commits cite but CHANGELOG.md never mentions;
3. fix/feat/perf commits that cite no issue and didn't touch CHANGELOG.md;
4. `labels:` and `try:` comments that name a label or setting the app doesn't have.

A commit users won't notice opts out with a "Changelog: none" line in its message.
"""
import re
import subprocess
import sys

XML = "manager/src/main/res/xml/"
STRINGS = "manager/src/main/res/values/strings.xml"
ROW = re.compile(r"<[\w.]+\s[^>]*?android:key=\"([a-z0-9_]+)\"[^>]*>", re.S)
USER_FACING = re.compile(r"(fix|feat|perf)(\([^)]*\))?!?: ")
MAX_LISTED = 60
LABELS = {"new", "security", "privacy", "fix", "look", "developer"}  # NAMES in ChangeLabels.kt


def bad_comments(changelog, keys):
    for line in changelog.splitlines():
        title = re.match(r"- \*\*(.+?)\*\*", line)
        if not title:
            continue
        for names in re.findall(r"<!--\s*labels:\s*(.*?)\s*-->", line, re.I):
            for name in names.split(","):
                if name.strip().lower() not in LABELS:
                    yield f"{title.group(1)}: no label `{name.strip()}`"
        for key in re.findall(r"<!--\s*try:\s*(.*?)\s*-->", line, re.I):
            if key not in keys:
                yield f"{title.group(1)}: no setting `{key}`"


def git(*args):
    p = subprocess.run(["git", *args], capture_output=True, text=True)
    return p.stdout if p.returncode == 0 else ""


def settings(ref):
    """key -> (is experimental, title reference) for every settings row at ref."""
    rows = {}
    for path in git("ls-tree", "--name-only", ref, XML).split():
        on_page = path.endswith("/settings_experimental.xml")
        for m in ROW.finditer(git("show", f"{ref}:{path}")):
            row = m.group(0)
            title = re.search(r'android:title="@string/(\w+)"', row)
            experimental = on_page or 'badgeType="experimental"' in row
            old = rows.get(m.group(1), (False, None))
            rows[m.group(1)] = (old[0] or experimental, title.group(1) if title else old[1])
    return rows


def graduated(base, head):
    before, now = settings(base), settings(head)
    strings = dict(re.findall(r'<string name="(\w+)"[^>]*>(.*?)</string>', git("show", f"{head}:{STRINGS}"), re.S))
    for key, (experimental, _) in sorted(before.items()):
        if experimental and key in now and not now[key][0] and not key.startswith("category_"):
            yield key, strings.get(now[key][1] or "", key).replace("\\'", "'")


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    base, head = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "HEAD"
    if not git("rev-parse", "-q", "--verify", f"{base}^{{commit}}"):
        sys.exit(f"unknown base: {base}")
    changelog = git("show", f"{head}:CHANGELOG.md")
    announced = [line.lower() for line in changelog.splitlines() if "out of experimental" in line.lower()]

    left = [(k, t) for k, t in graduated(base, head) if not any(t.lower() in line for line in announced)]
    issues, silent = {}, []
    for entry in git("log", "--no-merges", "--name-only", "--format=%x02%h%x01%s%x01%b%x01", f"{base}..{head}").split("\x02"):
        if not entry.strip():
            continue
        sha, subject, body, files = entry.split("\x01")
        if not USER_FACING.match(subject) or re.search(r"^changelog: none\s*$", body, re.I | re.M):
            continue
        cited = set(re.findall(r"#(\d+)\b", subject + "\n" + body))
        for n in cited:
            if not re.search(rf"#{n}\b", changelog):
                issues.setdefault(int(n), f"{subject} ({sha})")
        if not cited and "CHANGELOG.md" not in files.split():
            silent.append(f"{subject} ({sha})")

    print(f"## Changelog coverage since {base}\n")

    def section(title, lines):
        print(f"### {title}: {len(lines)}\n")
        for line in lines[:MAX_LISTED]:
            print(f"- {line}")
        if len(lines) > MAX_LISTED:
            print(f"- ...and {len(lines) - MAX_LISTED} more")
        print()

    section("Left Experimental without an entry", [f"{t} (`{k}`)" for k, t in left])
    section("Issues cited by commits but not in CHANGELOG.md", [f"#{n}: {s}" for n, s in sorted(issues.items())])
    section("User-facing commits with no issue and no CHANGELOG.md change", silent)
    section("Labels and settings that don't exist", list(bad_comments(changelog, settings(head))))


if __name__ == "__main__":
    main()
