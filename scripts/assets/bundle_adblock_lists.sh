#!/usr/bin/env bash
set -euo pipefail

# Downloads and compresses Brave's default adblock filter lists individually by list ID
# (easylist, easyprivacy, brave_specific, ublock_filters) plus a combined fallback bundle
# under app/src/main/assets/adblock/ for offline APK bundling.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
OUT_DIR="$ROOT_DIR/app/src/main/assets/adblock"
OUT_GZ="$OUT_DIR/brave_default_lists.txt.gz"
mkdir -p "$OUT_DIR"

if [ -s "$OUT_DIR/easylist.txt.gz" ] && \
   [ -s "$OUT_DIR/easyprivacy.txt.gz" ] && \
   [ -s "$OUT_DIR/brave_specific.txt.gz" ] && \
   [ -s "$OUT_DIR/ublock_filters.txt.gz" ] && \
   [ "${FORCE_REFRESH_ADBLOCK_LISTS:-0}" != "1" ]; then
  echo "Per-list Brave adblock filter bundles already exist in $OUT_DIR"
  exit 0
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

COMBINED="$TMP_DIR/brave_default_lists.txt"
: > "$COMBINED"

TOTAL_FETCHED=0

fetch_group() {
  local GROUP_ID="$1"
  shift
  local GROUP_FILE="$TMP_DIR/${GROUP_ID}.txt"
  : > "$GROUP_FILE"
  local GROUP_FETCHED=0

  for URL in "$@"; do
    local NAME
    NAME="$(basename "$URL")"
    local DEST="$TMP_DIR/${GROUP_ID}_${NAME}"
    echo "Fetching [$GROUP_ID] filter list: $URL"
    if curl -fsSL --retry 3 --retry-delay 2 --max-time 45 "$URL" -o "$DEST" && [ -s "$DEST" ]; then
      {
        echo "! Source: $URL"
        grep -v -E '^[[:space:]]*($|!|\[Adblock)' "$DEST" || true
        echo ""
      } >> "$GROUP_FILE"
      GROUP_FETCHED=$((GROUP_FETCHED + 1))
      TOTAL_FETCHED=$((TOTAL_FETCHED + 1))
    else
      echo "WARNING: Failed to fetch $URL; continuing with remaining lists." >&2
    fi
  done

  if [ "$GROUP_FETCHED" -gt 0 ] && [ -s "$GROUP_FILE" ]; then
    gzip -9 -c "$GROUP_FILE" > "$OUT_DIR/${GROUP_ID}.txt.gz"
    cat "$GROUP_FILE" >> "$COMBINED"
    echo "Bundled $GROUP_ID ($(wc -l < "$GROUP_FILE" | xargs) lines -> $(wc -c < "$OUT_DIR/${GROUP_ID}.txt.gz" | xargs) bytes)"
  fi
}

fetch_group "easylist" \
  "https://easylist.to/easylist/easylist.txt"

fetch_group "easyprivacy" \
  "https://easylist.to/easylist/easyprivacy.txt"

fetch_group "brave_specific" \
  "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-unbreak.txt" \
  "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-specific.txt"

fetch_group "ublock_filters" \
  "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt" \
  "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt" \
  "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt"

if [ "$TOTAL_FETCHED" -eq 0 ] || [ ! -s "$COMBINED" ]; then
  echo "ERROR: Could not fetch any Brave adblock filter lists." >&2
  exit 1
fi

gzip -9 -c "$COMBINED" > "$OUT_GZ"
RULE_COUNT="$(wc -l < "$COMBINED" | xargs)"
GZ_BYTES="$(wc -c < "$OUT_GZ" | xargs)"
echo "Bundled $TOTAL_FETCHED Brave filter lists ($RULE_COUNT lines) into per-list assets + $OUT_GZ ($GZ_BYTES bytes)"
