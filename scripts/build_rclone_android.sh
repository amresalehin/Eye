#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles rclone's librclone as a static C archive (librclone.a + librclone.h)
# for Android ABIs using Go + Android NDK Clang.
#
# Output layout:
#   third_party/rclone-android/<abi>/lib/librclone.a
#   third_party/rclone-android/<abi>/include/librclone.h
#
# Usage: bash scripts/build_rclone_android.sh [arm64-v8a|x86_64|arm64-v8a,x86_64]

RCLONE_VERSION="${RCLONE_VERSION:-v1.76.1}"
ANDROID_API="${ANDROID_API:-26}"
TARGET_ABIS="${1:-${TARGET_ABIS:-arm64-v8a}}"

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK_DIR="$ROOT_DIR/third_party/rclone-src"
OUT_BASE="$ROOT_DIR/third_party/rclone-android"

if ! command -v go >/dev/null 2>&1; then
  echo "ERROR: Go toolchain (go) is required to build librclone for Android." >&2
  exit 1
fi

NDK_ROOT="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK_ROOT" ]; then
  SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [ -n "$SDK_ROOT" ] && [ -d "$SDK_ROOT/ndk" ]; then
    NDK_ROOT="$(find "$SDK_ROOT/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
  fi
fi
if [ -z "$NDK_ROOT" ] || [ ! -d "$NDK_ROOT" ]; then
  echo "ERROR: ANDROID_NDK_HOME / ANDROID_NDK_ROOT not found" >&2
  exit 1
fi

HOST_OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
HOST_ARCH="$(uname -m)"
case "$HOST_OS" in
  linux)  PREBUILT_TAG="linux-x86_64" ;;
  darwin) PREBUILT_TAG="darwin-x86_64" ;;
  *)
    echo "ERROR: Unsupported host OS for NDK prebuilt toolchain: $HOST_OS ($HOST_ARCH)" >&2
    exit 1
    ;;
esac

TOOLCHAIN="$NDK_ROOT/toolchains/llvm/prebuilt/$PREBUILT_TAG"
if [ ! -d "$TOOLCHAIN" ]; then
  TOOLCHAIN="$(find "$NDK_ROOT/toolchains/llvm/prebuilt" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
fi
if [ -z "$TOOLCHAIN" ] || [ ! -d "$TOOLCHAIN" ]; then
  echo "ERROR: NDK LLVM toolchain not found under $NDK_ROOT/toolchains/llvm/prebuilt" >&2
  exit 1
fi

mkdir -p "$WORK_DIR" "$OUT_BASE"

RCLONE_TAR="rclone-${RCLONE_VERSION}.tar.gz"
RCLONE_SRC="$WORK_DIR/rclone-${RCLONE_VERSION#v}"

if [ ! -f "$WORK_DIR/$RCLONE_TAR" ]; then
  echo "Downloading rclone ${RCLONE_VERSION}..."
  curl -fsSL "https://github.com/rclone/rclone/archive/refs/tags/${RCLONE_VERSION}.tar.gz" \
    -o "$WORK_DIR/$RCLONE_TAR"
fi

if [ ! -f "$RCLONE_SRC/go.mod" ]; then
  rm -rf "$RCLONE_SRC"
  mkdir -p "$RCLONE_SRC"
  tar -xzf "$WORK_DIR/$RCLONE_TAR" -C "$RCLONE_SRC" --strip-components=1
fi

echo "Using Go: $(go version)"
echo "Using rclone source: $RCLONE_SRC ($RCLONE_VERSION)"

IFS=',' read -ra ABI_LIST <<< "$TARGET_ABIS"
for ABI in "${ABI_LIST[@]}"; do
  ABI="$(echo "$ABI" | xargs)"
  [ -n "$ABI" ] || continue

  case "$ABI" in
    arm64-v8a)
      GO_ARCH="arm64"
      TARGET_TRIPLE="aarch64-linux-android"
      ;;
    x86_64)
      GO_ARCH="amd64"
      TARGET_TRIPLE="x86_64-linux-android"
      ;;
    *)
      echo "Unsupported ABI: $ABI" >&2
      exit 1
      ;;
  esac

  ABI_OUT="$OUT_BASE/$ABI"
  if [ -f "$ABI_OUT/lib/librclone.a" ] && [ -f "$ABI_OUT/include/librclone.h" ]; then
    echo "librclone.a already built for $ABI at $ABI_OUT"
    continue
  fi

  CC_BIN="${TOOLCHAIN}/bin/${TARGET_TRIPLE}${ANDROID_API}-clang"
  CXX_BIN="${TOOLCHAIN}/bin/${TARGET_TRIPLE}${ANDROID_API}-clang++"
  if [ ! -x "$CC_BIN" ]; then
    echo "ERROR: NDK compiler not found: $CC_BIN" >&2
    exit 1
  fi

  mkdir -p "$ABI_OUT/lib" "$ABI_OUT/include"

  echo "Building librclone.a ($RCLONE_VERSION) for $ABI (GOARCH=$GO_ARCH, API=$ANDROID_API)..."
  pushd "$RCLONE_SRC" >/dev/null
  CGO_ENABLED=1 \
  GOOS=android \
  GOARCH="$GO_ARCH" \
  CC="$CC_BIN" \
  CXX="$CXX_BIN" \
  AR="${TOOLCHAIN}/bin/llvm-ar" \
  CGO_CFLAGS="-O2 -fPIC" \
  CGO_LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384" \
  go build \
    -buildmode=c-archive \
    -trimpath \
    -tags "noselfupdate" \
    -ldflags="-s -w -X github.com/rclone/rclone/fs.Version=${RCLONE_VERSION}" \
    -o "$ABI_OUT/lib/librclone.a" \
    ./librclone
  popd >/dev/null

  if [ -f "$ABI_OUT/lib/librclone.h" ]; then
    mv -f "$ABI_OUT/lib/librclone.h" "$ABI_OUT/include/librclone.h"
  fi

  if [ ! -f "$ABI_OUT/lib/librclone.a" ] || [ ! -f "$ABI_OUT/include/librclone.h" ]; then
    echo "ERROR: Expected outputs missing for $ABI in $ABI_OUT" >&2
    exit 1
  fi

  echo "Built librclone.a for $ABI -> $ABI_OUT/lib/librclone.a ($(stat -c '%s' "$ABI_OUT/lib/librclone.a" 2>/dev/null || wc -c < "$ABI_OUT/lib/librclone.a") bytes)"
done
