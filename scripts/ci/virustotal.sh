#!/usr/bin/env bash
# Uploads release files to VirusTotal and prints a markdown table with a link and result for each.
# Usage: VIRUSTOTAL_API_KEY=... scripts/ci/virustotal.sh FILE...
# A detection is a warning, not a failure: one engine flagging a privileged app is common and
# needs a person to look. The free key allows 4 requests a minute, hence the waits.
set -euo pipefail
API=https://www.virustotal.com/api/v3
vt() { sleep 16; curl -sS --fail-with-body --retry 3 --retry-delay 30 --max-time 300 -H @<(printf 'x-apikey: %s' "$VIRUSTOTAL_API_KEY") "$@"; }

echo "| File | Result |"
echo "|:--|:--|"
for f in "$@"; do
  name=$(basename "$f")
  link="https://www.virustotal.com/gui/file/$(sha256sum "$f" | cut -d' ' -f1)"
  url=$API/files
  # Files over 32 MB need a one-time upload address.
  if [ "$(stat -c %s "$f")" -gt 32000000 ]; then url=$(vt "$API/files/upload_url" | jq -r .data); fi
  id=$(vt -F "file=@\"$f\"" "$url" | jq -r '.data.id // empty') || id=""
  result="Not finished"
  for _ in $(seq 20); do
    [ -n "$id" ] || break
    a=$(vt "$API/analyses/$id") || continue
    [ "$(jq -r .data.attributes.status <<<"$a")" = completed ] || { sleep 14; continue; }
    bad=$(jq '.data.attributes.stats | .malicious + .suspicious' <<<"$a")
    all=$(jq '.data.attributes.stats | .malicious + .suspicious + .undetected + .harmless' <<<"$a")
    result="$bad of $all engines flagged it"
    [ "$bad" = 0 ] || echo "::warning::$name: $result, see $link" >&2
    break
  done
  echo "| $name | [$result]($link) |"
done
