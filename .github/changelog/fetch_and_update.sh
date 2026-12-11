#!/usr/bin/env bash
# Fetches Core's changelog page chunk by chunk into page-<n>.json (request bodies in body-<n>.json) in
# the working directory, then runs `update` on the chunks fetched. Usage: fetch_and_update.sh <list file>
set -eu
parser="$(dirname "$0")/pebbleos_changelog.py"
list=$1
python3 "$parser" request --chunk 0 --out body-0.json
chunk=0
while :; do
  # curl's error messages can quote response bytes (tag curl-8_18_0, lib/content_encoding.c,
  # Curl_build_unencoding_stack), so they are dropped and its exit code is logged instead.
  # --max-filesize counts bytes before --compressed decoding (same tag, lib/sendf.c, cw_download_write),
  # so the parser bounds each saved response again.
  code=0
  status=$(curl -s --compressed --max-time 60 --max-filesize 5M -o "page-$chunk.json" -w '%{http_code}' \
    -A 'Gravel-changelog-list (+https://github.com/david-cant-code/pebble-app-degoogled)' \
    -H 'content-type: application/json' \
    -X POST 'https://ndocs.repebble.com/api/v3/loadPageChunk' \
    --data-binary @"body-$chunk.json" 2>/dev/null) || code=$?
  [ "$code" = 0 ] || echo "curl exited $code on response $((chunk + 1))"
  [ "${status:-000}" = 200 ] || break
  next=$((chunk + 1))
  python3 "$parser" request --chunk "$next" --after "page-$chunk.json" --out "body-$next.json" || break
  [ -f "body-$next.json" ] || break
  chunk=$next
done
pages=()
for ((i = 0; i <= chunk; i++)); do pages+=(--page "page-$i.json"); done
python3 "$parser" update "${pages[@]}" --status "${status:-000}" --list "$list" \
  --now "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
