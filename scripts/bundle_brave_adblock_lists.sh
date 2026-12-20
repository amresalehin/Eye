#!/usr/bin/env bash
set -euo pipefail

# Downloads and compresses Brave's default adblock filter lists (EasyList, EasyPrivacy,
# Brave-specific & unbreak lists, and uBlock Origin base/privacy/unbreak lists) into
# app/src/main/assets/adblock/brave_default_lists.txt.gz for offline APK bundling.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="$ROOT_DIR/app/src/main/assets/adblock"
OUT_GZ="$OUT_DIR/brave_default_lists.txt.gz"
mkdir -p "$OUT_DIR"

if [ -s "$OUT_GZ" ] && [ "${FORCE_REFRESH_ADBLOCK_LISTS:-0}" != "1" ]; then
  echo "Brave adblock filter bundle already exists at $OUT_GZ ($(wc -c < "$OUT_GZ") bytes)"
  exit 0
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

COMBINED="$TMP_DIR/brave_default_lists.txt"
: > "$COMBINED"

LIST_URLS=(
  "https://easylist.to/easylist/easylist.txt"
  "https://easylist.to/easylist/easyprivacy.txt"
  "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-unbreak.txt"
  "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-specific.txt"
  "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt"
  "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt"
  "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt"
)

FETCHED=0
for URL in "${LIST_URLS[@]}"; do
  NAME="$(basename "$URL")"
  DEST="$TMP_DIR/$NAME"
  echo "Fetching Brave filter list: $URL"
  if curl -fsSL --retry 3 --retry-delay 2 --max-time 45 "$URL" -o "$DEST" && [ -s "$DEST" ]; then
    {
      echo "! Source: $URL"
      # Strip comment-only and blank lines to keep the bundled asset compact while preserving all rules
      grep -v -E '^[[:space:]]*($|!|\[Adblock)' "$DEST" || true
      echo ""
    } >> "$COMBINED"
    FETCHED=$((FETCHED + 1))
  else
    echo "WARNING: Failed to fetch $URL; continuing with remaining lists." >&2
  fi
done

if [ "$FETCHED" -eq 0 ] || [ ! -s "$COMBINED" ]; then
  echo "ERROR: Could not fetch any Brave adblock filter lists." >&2
  exit 1
fi

gzip -9 -c "$COMBINED" > "$OUT_GZ"
RULE_COUNT="$(wc -l < "$COMBINED" | xargs)"
GZ_BYTES="$(wc -c < "$OUT_GZ" | xargs)"
echo "Bundled $FETCHED Brave filter lists ($RULE_COUNT lines) into $OUT_GZ ($GZ_BYTES bytes)"
