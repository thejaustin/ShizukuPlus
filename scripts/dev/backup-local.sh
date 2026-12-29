#!/usr/bin/env bash
# Copies all work that isn't on GitHub (unpushed branches, stashes, uncommitted files) into git bundles.
# Usage: bash scripts/dev/backup-local.sh [DIR]   (default ~/backups/shizukuplus-<date>-<time>)
# Uploads nothing and leaves the index and files alone. Restore: git fetch <file>.bundle 'refs/*:refs/restored/*'
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
out="${1:-$HOME/backups/shizukuplus-$(date +%F-%H%M)}"
mkdir -p "$out" && chmod 700 "$out"
idx="$(mktemp)"
trap 'rm -f "$idx"' EXIT
cp "$(git rev-parse --git-path index)" "$idx"
GIT_INDEX_FILE="$idx" git add -u
git ls-files -o --exclude-standard -z | GIT_INDEX_FILE="$idx" xargs -0 -r git add --
snap="$(git commit-tree "$(GIT_INDEX_FILE="$idx" git write-tree)" -p HEAD -m "snapshot: uncommitted work")"
git update-ref "refs/snapshots/$(date +%F-%H%M)" "$snap"
stash=(); git rev-parse -q --verify refs/stash >/dev/null && stash=(refs/stash)
git bundle create -q "$out/app.bundle" --branches --glob='refs/snapshots/*' "${stash[@]}" --not --remotes=origin
git bundle verify -q "$out/app.bundle"
if [ -n "$(git -C api rev-list --branches --not --remotes -n 1)" ]; then
    git -C api bundle create -q "$out/api.bundle" --branches --not --remotes
    git -C api bundle verify -q "$out/api.bundle"
fi
du -sh "$out"
