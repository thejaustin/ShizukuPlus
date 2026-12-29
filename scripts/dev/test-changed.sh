#!/usr/bin/env bash
# Runs only the unit tests in the packages of files changed since BASE (default HEAD), for quick
# feedback while working. It is not the final check: run every test before a commit or push.
# Usage: bash scripts/dev/test-changed.sh [BASE] [-- gradle args]
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
base=HEAD
if [ $# -gt 0 ] && [ "$1" != "--" ]; then base="$1"; shift; fi
[ "${1:-}" = "--" ] && shift
files="$( (git diff --name-only "$base"; git ls-files -o --exclude-standard) | sort -u)"
args=()
for m in manager:testShizukuplusDebugUnitTest server:testDebugUnitTest database:testDebugUnitTest; do
    mod="${m%%:*}"
    filters=()
    while read -r pkg; do
        [ -n "$pkg" ] && [ -d "$mod/src/test/java/$pkg" ] || continue
        # Class names, not "package.*Test": Gradle's * also matches every package below it.
        while read -r t; do filters+=(--tests "$(tr / . <<<"$pkg").$(basename "$t" .kt)"); done \
            < <(find "$mod/src/test/java/$pkg" -maxdepth 1 -name '*Test.kt' ! -name '*RenderTest.kt')
    done < <(sed -nE "s#^$mod/src/(main|test)/java/(.*)/[^/]+\\.(kt|java)\$#\\2#p" <<<"$files" | sort -u)
    [ ${#filters[@]} -gt 0 ] && args+=(":$m" "${filters[@]}")
done
if [ ${#args[@]} -eq 0 ]; then echo "No tests next to the changed files. Run the full tests."; exit 0; fi
printf '%s ' "${args[@]}"; echo
[ -n "${DRY_RUN:-}" ] || bash gradlew "${args[@]}" "$@"
