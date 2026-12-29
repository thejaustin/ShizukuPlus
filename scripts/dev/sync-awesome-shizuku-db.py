#!/usr/bin/env python3
"""
Syncs verified Android apps from rushiranpise/shizuku-modules (which indexes
timschneeb/awesome-shizuku and related Shizuku repos) into
database/src/main/assets/app_context_db.json.

Extracts exact Android applicationId values directly from each repo's build
file / manifest marker (never guessing package names), preserves all existing
hand-curated entries, maps categories to ShizukuPlus's SUPPORTED_PLUS_FEATURES,
and bumps `revision` when new apps are added.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import re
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


def main() -> int:
    parser = argparse.ArgumentParser(description="Expand app_context_db.json from verified Shizuku repos")
    parser.add_argument("--db", type=Path, default=DEFAULT_DB_PATH)
    parser.add_argument("--min-stars", type=int, default=25)
    parser.add_argument("--limit", type=int, default=500)
    parser.add_argument("--workers", type=int, default=16)
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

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
