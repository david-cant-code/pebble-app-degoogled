#!/usr/bin/env bash
# Fetches Core's changelog page into page.html in the working directory, then runs `update` on it.
# Usage: fetch_and_update.sh <list file>
set -eu
parser="$(dirname "$0")/pebbleos_changelog.py"
list=$1
# curl's error messages can quote response bytes (tag curl-8_18_0, lib/content_encoding.c,
# Curl_build_unencoding_stack), so they are dropped and `update` logs its exit code instead.
# --max-filesize counts bytes before --compressed decoding (same tag, lib/sendf.c, cw_download_write),
# so the parser bounds the saved page again.
code=0
status=$(curl -s --compressed --max-time 60 --max-filesize 5M -o page.html -w '%{http_code}' \
  -A 'Gravel-changelog-list (+https://github.com/david-cant-code/pebble-app-degoogled)' \
  'https://repebble.com/changelog/pebbleos' 2>/dev/null) || code=$?
python3 "$parser" update --page page.html --curl-exit "$code" --status "$status" --list "$list" \
  --now "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
