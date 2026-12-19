#!/usr/bin/env bash
set -euo pipefail

# Fetches upstream bearcraft-studios/capcraft-android, patches its Android Gradle project
# into an embeddable Android library module (`io.github.artcraftandroid.capcraft:app`) for
# composite Gradle bundling into Emre Gallery, and builds/fetches the native FFmpeg +
# sherpa-onnx libraries required by cargo-ndk.
#
# Usage:
#   bash scripts/prepare_capcraft.sh [arm64-v8a|x86_64|arm64-v8a,x86_64] [--patch-only]

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CAPCRAFT_REPO="${CAPCRAFT_REPO:-https://github.com/bearcraft-studios/capcraft-android.git}"
CAPCRAFT_TAG="${CAPCRAFT_TAG:-v0.0.4-beta}"
TARGET_DIR="$ROOT_DIR/third_party/capcraft-android"
MARKER_FILE="$TARGET_DIR/.emre_embedded_patched_${CAPCRAFT_TAG}"

TARGET_ABIS="arm64-v8a"
PATCH_ONLY="false"

for arg in "$@"; do
  case "$arg" in
    --patch-only)
      PATCH_ONLY="true"
      ;;
    *)
      TARGET_ABIS="$arg"
      ;;
  esac
done

if [ ! -f "$TARGET_DIR/src/Cargo.toml" ]; then
  echo "Cloning bearcraft-studios/capcraft-android ($CAPCRAFT_TAG) into $TARGET_DIR ..."
  rm -rf "$TARGET_DIR"
  mkdir -p "$(dirname "$TARGET_DIR")"
  git clone --depth 1 --branch "$CAPCRAFT_TAG" "$CAPCRAFT_REPO" "$TARGET_DIR"
else
  echo "Using existing CapCraft checkout at $TARGET_DIR"
fi

if [ ! -f "$MARKER_FILE" ]; then
  echo "Patching CapCraft into an embeddable Android library module..."
  python3 "$ROOT_DIR/scripts/patch_capcraft_library.py" "$TARGET_DIR"
  touch "$MARKER_FILE"
else
  echo "CapCraft $CAPCRAFT_TAG already patched ($MARKER_FILE)"
fi

if [ "$PATCH_ONLY" = "true" ]; then
  echo "CapCraft $CAPCRAFT_TAG patched (native FFmpeg/sherpa-onnx skipped due to --patch-only)."
  exit 0
fi

SRC_DIR="$TARGET_DIR/src"
IFS=',' read -ra ABI_LIST <<< "$TARGET_ABIS"
for ABI in "${ABI_LIST[@]}"; do
  ABI="$(echo "$ABI" | xargs)"
  [ -n "$ABI" ] || continue

  case "$ABI" in
    arm64-v8a)
      RUST_TARGET="aarch64-linux-android"
      ;;
    x86_64)
      RUST_TARGET="x86_64-linux-android"
      ;;
    *)
      echo "Unsupported CapCraft ABI: $ABI" >&2
      exit 1
      ;;
  esac

  if command -v rustup >/dev/null 2>&1; then
    if ! (cd "$SRC_DIR" && rustup target list --installed 2>/dev/null | grep -Fxq "$RUST_TARGET"); then
      echo "Ensuring pinned Rust toolchain and target $RUST_TARGET for CapCraft..."
      (cd "$SRC_DIR" && rustup toolchain install && rustup target add "$RUST_TARGET")
    else
      echo "Pinned Rust toolchain and target $RUST_TARGET already installed for CapCraft."
    fi
  fi

  FFMPEG_OUT="$SRC_DIR/vendor/ffmpeg/$RUST_TARGET"
  if [ ! -d "$FFMPEG_OUT/lib" ] || [ -z "$(ls -A "$FFMPEG_OUT/lib" 2>/dev/null || true)" ]; then
    echo "Building FFmpeg static libraries for $ABI ($RUST_TARGET)..."
    bash "$SRC_DIR/scripts/ffmpeg-mobile.sh" "$RUST_TARGET"
  else
    echo "FFmpeg for $ABI ($RUST_TARGET) already built at $FFMPEG_OUT"
  fi

  SHERPA_OUT="$SRC_DIR/vendor/sherpa-onnx/jniLibs/$ABI"
  if [ ! -f "$SHERPA_OUT/libsherpa-onnx-c-api.so" ]; then
    echo "Fetching sherpa-onnx runtime libraries for $ABI ($RUST_TARGET)..."
    bash "$SRC_DIR/scripts/sherpa-mobile.sh" "$RUST_TARGET"
  else
    echo "sherpa-onnx for $ABI already fetched at $SHERPA_OUT"
  fi
done

echo "CapCraft $CAPCRAFT_TAG is ready for composite Gradle bundling (ABIs: $TARGET_ABIS)."
