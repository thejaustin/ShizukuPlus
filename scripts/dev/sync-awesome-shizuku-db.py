#!/usr/bin/env python3
"""
Syncs verified Android apps from rushiranpise/shizuku-modules (which indexes
timschneeb/awesome-shizuku and related Shizuku repos) into
database/src/main/assets/app_context_db.json.

Extracts exact Android applicationId values directly from each repo's build
file / manifest marker (never guessing package names), preserves all existing
hand-curated entries, maps categories to ShizukuPlus's SUPPORTED_PLUS_FEATURES,
and bumps `revision` when new apps are added.

With --awesome it reads timschneeb/awesome-shizuku itself. That list's own text
is CC-BY-SA 3.0, so it is never copied: descriptions come from each app's GitHub
page, or from --descriptions (a JSON file of {"app.id": "Name: text"}).
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import re
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

REPOS_JSON_URL = "https://raw.githubusercontent.com/rushiranpise/shizuku-modules/main/data/repos.json"
DEFAULT_DB_PATH = Path("database/src/main/assets/app_context_db.json")

# Must stay in sync with AppContextManager.SUPPORTED_PLUS_FEATURES
CATEGORY_ENHANCEMENTS: dict[str, list[str]] = {
    "Installer & app stores": ["package_governor_plus"],
    "Software management": ["package_governor_plus"],
    "Patching": ["package_governor_plus"],
    "Privacy": ["package_governor_plus", "network_governor_plus"],
    "Network": ["network_governor_plus"],
    "Display management": ["display_tuner_plus", "window_manager_plus"],
    "Customization": ["overlay_manager_plus"],
    "File management": ["storage_proxy"],
    "Terminals": ["shell_interceptor"],
    "Development utilities": ["shell_interceptor"],
    "Automation": ["shell_interceptor", "activity_manager_plus"],
    "AI agents": ["shell_interceptor", "activity_manager_plus"],
    "Power management": ["activity_manager_plus", "task_manager_plus"],
}

APP_ID_PATTERNS = [
    re.compile(r'applicationId\s*(?:=|\s)\s*["\']([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z][a-zA-Z0-9_]*){1,6})["\']'),
    re.compile(r'namespace\s*(?:=|\s)\s*["\']([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z][a-zA-Z0-9_]*){1,6})["\']'),
    re.compile(r'package\s*=\s*["\']([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z][a-zA-Z0-9_]*){1,6})["\']'),
]

IGNORED_PREFIXES = (
    "com.example.",
    "org.example.",
    "com.android.",
    "androidx.",
    "rikka.shizuku",
    "moe.shizuku",
    "af.shizuku",
)


def fetch_text(url: str, timeout: int = 10) -> str | None:
    req = urllib.request.Request(url, headers={"User-Agent": "ShizukuPlus-DbSync/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            if resp.status == 200:
                return resp.read().decode("utf-8", errors="ignore")
    except Exception:
        return None
    return None


def extract_app_id(text: str) -> str | None:
    for pat in APP_ID_PATTERNS:
        m = pat.search(text)
        if m:
            pkg = m.group(1).strip()
            if any(pkg.startswith(p) for p in IGNORED_PREFIXES):
                continue
            if pkg.count(".") >= 1 and len(pkg) <= 90:
                return pkg
    return None


def resolve_repo(repo: dict) -> tuple[str, dict] | None:
    full_name = repo.get("full_name") or ""
    marker = (repo.get("marker") or "").lstrip("/")
    if not full_name:
        return None

    candidate_paths = []
    if marker:
        candidate_paths.append(marker)
    for fallback in ("app/build.gradle.kts", "app/build.gradle", "android/app/build.gradle.kts", "android/app/build.gradle"):
        if fallback not in candidate_paths:
            candidate_paths.append(fallback)

    pkg = None
    for rel in candidate_paths[:2]:
        text = fetch_text(f"https://raw.githubusercontent.com/{full_name}/HEAD/{rel}")
        if text:
            pkg = extract_app_id(text)
            if pkg:
                break
    if not pkg:
        return None

    repo_name = full_name.split("/")[-1]
    raw_desc = (repo.get("description") or "").strip()
    raw_desc = re.sub(r"\s+", " ", raw_desc)
    if len(raw_desc) > 150:
        raw_desc = raw_desc[:147].rstrip() + "..."
    desc = f"{repo_name}: {raw_desc}" if raw_desc else f"{repo_name}: Shizuku-compatible Android app."

    entry: dict = {
        "description": desc,
        "verified": True,
        "shizuku_aware": True,
    }
    enhancements = CATEGORY_ENHANCEMENTS.get(repo.get("category") or "", [])
    if enhancements:
        entry["enhancements"] = enhancements
    return pkg, entry


AWESOME_README_URL = "https://raw.githubusercontent.com/timschneeb/awesome-shizuku/HEAD/README.md"
# Shizuku forks are not apps that use Shizuku.
AWESOME_SKIP_SECTIONS = {"Shizuku implementations"}
# Repos that ship more than one app; anywhere else, two IDs means "look by hand".
AWESOME_MULTI_APP_REPOS = {"Katsuyamaki/DroidOS", "SimpleAppProjects/SimpleWear", "huuunleashed/BooxUltimatum"}
_ID = r"[A-Za-z]\w*(?:\.\w+)+"
_APP_ID = re.compile(r"^\s*applicationId\s*(?:=\s*|\(\s*|\s)[\"'](" + _ID + r")[\"']", re.M)
_NAMESPACE = re.compile(r"^\s*namespace\s*(?:=\s*|\(\s*|\s)[\"'](" + _ID + r")[\"']", re.M)
_SUFFIX = re.compile(r"applicationIdSuffix\s*(?:=\s*|\(\s*|\s)[\"'](\.?[\w.]+)[\"']")
_TEST_BUILD = re.compile(r"debug|dev|test|alpha|beta|nightly|preview|canary|snapshot|staging|benchmark|regression|showcase|validation|minified|profilecapture|^(ci|diag|profile|smoke|clone|nolauncher)$", re.I)


def parse_awesome(md: str) -> list[dict]:
    """The GitHub projects under "## Apps", once each, with their category."""
    top = section = ""
    seen: dict[str, dict] = {}
    for line in md.splitlines():
        if m := re.match(r"^(#+) (.*)", line):
            section = m[2].strip()
            if len(m[1]) == 2:
                top = section
        elif top == "Apps" and section not in AWESOME_SKIP_SECTIONS:
            m = re.match(r"^\s*[-*]\s.*?\[[^\]]+\]\(https?://github\.com/([\w.-]+/[\w.-]+?)(?:\.git)?(?:[/#?][^)]*)?\)", line)
            if m:
                seen.setdefault(m[1].lower(), {"repo": m[1], "category": section})
    return list(seen.values())


def read_app_ids(text: str) -> tuple[list[str], bool]:
    """(IDs of released builds, whether an ID is there that can't be read from the text)."""
    text = re.sub(r"(?<!:)//.*", "", text)
    ids = list(dict.fromkeys(_APP_ID.findall(text)))
    if not ids:
        if "applicationId" in text:
            return [], True
        if re.search(r"android\.application|androidApplication", text) and (m := _NAMESPACE.search(text)):
            ids = [m[1]]
    extra = [i + "." + x.lstrip(".") for i in ids for x in _SUFFIX.findall(text)]
    return [i for i in dict.fromkeys(ids + extra) if not _TEST_BUILD.search(i.rsplit(".", 1)[-1])], False


def github(path: str, token: str) -> dict | None:
    headers = {"User-Agent": "ShizukuPlus-DbSync/1.0"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    for _ in range(2):
        try:
            with urllib.request.urlopen(urllib.request.Request("https://api.github.com/" + path, headers=headers), timeout=20) as r:
                return json.load(r)
        except urllib.error.HTTPError as e:
            if e.code in (404, 409, 451):
                return None
        except Exception:
            pass
    return None


def resolve_awesome(item: dict, token: str) -> dict:
    info = github(f"repos/{item['repo']}", token)
    if not info:
        return item | {"why": "repo not readable"}
    item |= {"repo": info["full_name"], "about": info.get("description") or "", "archived": info["archived"]}
    tree = github(f"repos/{item['repo']}/git/trees/{info['default_branch']}?recursive=1", token)
    paths = [t["path"] for t in (tree or {}).get("tree", []) if re.search(r"(^|/)build\.gradle(\.kts)?$", t["path"])]
    in_app = re.compile(r"^(android/)?app/build")
    paths.sort(key=lambda p: (not in_app.match(p), p.count("/"), len(p)))
    ids: list[str] = []
    for p in paths[:10]:
        text = fetch_text(f"https://raw.githubusercontent.com/{item['repo']}/HEAD/{p}")
        found, unreadable = read_app_ids(text or "")
        if unreadable:
            return item | {"why": f"ID is computed in {p}"}
        ids += [i for i in found if i not in ids]
        if found and in_app.match(p):
            return item | {"ids": ids}
    if len(ids) > 1 and item["repo"] not in AWESOME_MULTI_APP_REPOS:
        return item | {"why": "several apps: " + ", ".join(ids)}
    return item | ({"ids": ids} if ids else {"why": "no app ID found"})


def tidy(text: str) -> str:
    text = re.sub(r"[^\x20-\x7e\u00a0-\u024f\u2010-\u2027]", "", text)
    text = re.sub(r"\s+", " ", text).strip(" -|/")
    return text if len(text) <= 150 else text[:147].rsplit(" ", 1)[0].rstrip(",;: ") + "..."


def sync_awesome(args: argparse.Namespace) -> int:
    md = fetch_text(AWESOME_README_URL, timeout=20)
    if not md:
        print("Failed to fetch awesome-shizuku", file=sys.stderr)
        return 1
    token = subprocess.run(["gh", "auth", "token"], capture_output=True, text=True).stdout.strip()
    written = json.loads(args.descriptions.read_text(encoding="utf-8")) if args.descriptions else {}
    db = json.loads(args.db.read_text(encoding="utf-8"))
    apps = db["apps"]
    before = len(apps)
    items = parse_awesome(md)
    with concurrent.futures.ThreadPoolExecutor(max_workers=min(args.workers, 8)) as pool:
        results = list(pool.map(lambda i: resolve_awesome(i, token), items))
    for r in results:
        for pkg in r.get("ids", []):
            if pkg in apps or pkg.startswith(("moe.shizuku", "rikka.shizuku", "af.shizuku")):
                continue
            about = tidy(r["about"])
            if pkg not in written and (len(about) < 15 or re.search(r"[\u3040-\u9fff]", r["about"])):
                print(f"NEEDS TEXT {pkg} ({r['repo']})")
                continue
            entry: dict = {
                "description": written.get(pkg) or f"{r['repo'].split('/')[1]}: {about}",
                "verified": True,
                "shizuku_aware": True,
            }
            if extra := CATEGORY_ENHANCEMENTS.get(r["category"]):
                entry["enhancements"] = extra
            apps[pkg] = entry
            print(f"+ {pkg} | {entry['description']}")
    for r in results:
        if "why" in r:
            print(f"SKIPPED {r['repo']}: {r['why']}")
    print(f"{len(items)} projects, {before} -> {len(apps)} apps")
    if len(apps) > before and not args.dry_run:
        db["revision"] = int(db["revision"]) + 1
        args.db.write_text(json.dumps(db, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"Wrote revision {db['revision']}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Expand app_context_db.json from verified Shizuku repos")
    parser.add_argument("--db", type=Path, default=DEFAULT_DB_PATH)
    parser.add_argument("--min-stars", type=int, default=25)
    parser.add_argument("--limit", type=int, default=500)
    parser.add_argument("--workers", type=int, default=16)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--awesome", action="store_true", help="read timschneeb/awesome-shizuku itself")
    parser.add_argument("--descriptions", type=Path, help="JSON of hand-written descriptions, for --awesome")
    args = parser.parse_args()
    if args.awesome:
        return sync_awesome(args)

    raw = fetch_text(REPOS_JSON_URL, timeout=20)
    if not raw:
        print("Failed to fetch repos.json", file=sys.stderr)
        return 1

    repos = json.loads(raw)
    candidates = [
        r for r in repos
        if r.get("verified") and not r.get("archived") and (r.get("stargazers_count") or 0) >= args.min_stars
    ]
    candidates.sort(key=lambda r: r.get("stargazers_count") or 0, reverse=True)
    candidates = candidates[: args.limit]
    print(f"Scanning {len(candidates)} verified repos (min_stars={args.min_stars}) with {args.workers} workers...")

    with open(args.db, "r", encoding="utf-8") as f:
        db = json.load(f)
    apps: dict = db.setdefault("apps", {})
    before = len(apps)

    added = 0
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
        for res in pool.map(resolve_repo, candidates):
            if res is None:
                continue
            pkg, entry = res
            if pkg not in apps:
                apps[pkg] = entry
                added += 1

    print(f"Resolved +{added} new verified apps (total {before} -> {len(apps)})")
    if added > 0 and not args.dry_run:
        db["revision"] = int(db.get("revision", 1)) + 1
        with open(args.db, "w", encoding="utf-8") as f:
            json.dump(db, f, indent=2, ensure_ascii=False)
            f.write("\n")
        print(f"Wrote {args.db} at revision {db['revision']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
