#!/usr/bin/env bash
# Runs the same checks as .github/workflows/pr-check.yml, in the same order, and exits non-zero
# on the first failure. Use it before pushing. It only checks: nothing here rewrites files.
#
#   bash scripts/dev/ci-local.sh          # everything
#   bash scripts/dev/ci-local.sh --quick  # guard, translations, formatting only (no Gradle build)
#
# Robolectric suites need x86, so on an ARM phone some unit tests fail with UnsatisfiedLinkError
# and only CI can run them. Pass --skip-tests to leave the unit tests out on such a device.
set -uo pipefail
cd "$(dirname "$0")/../.."

quick=0
skip_tests=0
for a in "$@"; do
    case "$a" in
        --quick) quick=1 ;;
        --skip-tests) skip_tests=1 ;;
        *) echo "unknown option: $a" >&2; exit 2 ;;
    esac
done

step() {
    local name="$1"
    shift
    echo "==> $name"
    "$@"
    local rc=$?
    if [ "$rc" -ne 0 ]; then
        echo "FAILED: $name (exit $rc)" >&2
        exit "$rc"
    fi
}

base="${CI_BASE_REF:-origin/master}"

step "Pre-push guard" bash pre-push-guard/scripts/pre_push_check.sh
step "Translations" python3 scripts/i18n/check_translations.py
step "Translation arrays" python3 scripts/i18n/check_arrays.py
step "Translation shrink" python3 scripts/i18n/check_shrink.py --base "$base"
step "Formatting" ./gradlew spotlessCheck

if [ "$quick" -eq 0 ]; then
    step "Lint" ./gradlew :manager:lint
    if [ "$skip_tests" -eq 0 ]; then
        step "Unit tests" ./gradlew --continue :manager:testShizukuplusDebugUnitTest :server:testDebugUnitTest :database:testDebugUnitTest
    fi
    step "Debug build" ./gradlew :manager:assembleDebug
fi

echo "All checks passed."
