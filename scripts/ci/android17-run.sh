#!/usr/bin/env bash
# Runs both modes of android17_consent.py in one emulator session (emulator-runner runs each
# script line in its own shell, so this is one script). Both modes always run; the status is the
# worse of the two, so the shipping-build observation survives a target-37 failure.
set -u
cd "$(dirname "$0")/../.."
mkdir -p consent-logs
rc=0
python3 scripts/ci/android17_consent.py --apk apks/target37.apk --mode target37 --out consent-logs/target37 || rc=1
python3 scripts/ci/android17_consent.py --apk apks/target36.apk --mode target36 --out consent-logs/target36 || rc=1
exit "$rc"
