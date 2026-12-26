#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
IMAGETOOLBOX_TAG="${IMAGETOOLBOX_TAG:-4.3.0-rc08}"
TARGET_DIR="$ROOT_DIR/third_party/ImageToolbox"
MARKER_FILE="$TARGET_DIR/.emre_embedded_patched_${IMAGETOOLBOX_TAG}"

if [ -f "$MARKER_FILE" ] && [ -f "$TARGET_DIR/settings.gradle.kts" ]; then
    echo "ImageToolbox $IMAGETOOLBOX_TAG is already fetched and patched at $TARGET_DIR"
    exit 0
fi

if [ ! -f "$TARGET_DIR/settings.gradle.kts" ]; then
    echo "Cloning T8RIN/ImageToolbox ($IMAGETOOLBOX_TAG) into $TARGET_DIR ..."
    rm -rf "$TARGET_DIR"
    mkdir -p "$(dirname "$TARGET_DIR")"
    git clone --depth 1 --branch "$IMAGETOOLBOX_TAG" https://github.com/T8RIN/ImageToolbox.git "$TARGET_DIR"
else
    echo "Using existing checkout at $TARGET_DIR"
fi

echo "Patching ImageToolbox into an embeddable FOSS Android library module..."
python3 "$ROOT_DIR/scripts/assets/patch_imagetoolbox_library.py" "$TARGET_DIR"

touch "$MARKER_FILE"
echo "ImageToolbox $IMAGETOOLBOX_TAG is ready for composite Gradle bundling."
