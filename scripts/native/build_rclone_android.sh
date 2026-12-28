#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles a lean build of rclone's librclone (librclone.so + librclone.h)
# for Android ABIs using Go + Android NDK Clang.
#
# Size optimization:
#   By default, upstream backend/all pulls in ~70 backends (Oracle OCI, Azure SDK,
#   HDFS/Kerberos, IBM Cloud, Proton/Gluon, Storj, Apache Arrow, etc.), inflating
#   the uncompressed 16KB-aligned librclone.so to ~65-75 MiB inside the APK.
#   We trim backend/all/all.go to the essential personal/cloud/NAS/virtual backends
#   (24 backends) while keeping the full rclone RC/RPC engine, OAuth, bisync, and serve.
#
# Output layout:
#   third_party/rclone-android/<abi>/lib/librclone.so
#   third_party/rclone-android/<abi>/include/librclone.h
#   app/src/main/jniLibs/<abi>/librclone.so
#
# Usage: bash scripts/native/build_rclone_android.sh [arm64-v8a|x86_64|arm64-v8a,x86_64]

RCLONE_VERSION="${RCLONE_VERSION:-v1.76.1}"
ANDROID_API="${ANDROID_API:-26}"
TARGET_ABIS="${1:-${TARGET_ABIS:-arm64-v8a}}"
# Set RCLONE_FULL_BACKENDS=1 to include all ~70 upstream backends instead of the lean mobile set.
RCLONE_FULL_BACKENDS="${RCLONE_FULL_BACKENDS:-0}"

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WORK_DIR="$ROOT_DIR/third_party/rclone-src"
OUT_BASE="$ROOT_DIR/third_party/rclone-android"
JNILIBS_BASE="$ROOT_DIR/app/src/main/jniLibs"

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

echo "Using Go: $(go version)"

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
  JNILIBS_OUT="$JNILIBS_BASE/$ABI"
  mkdir -p "$JNILIBS_OUT"

  if [ -f "$ABI_OUT/lib/librclone.so" ] && [ -f "$ABI_OUT/include/librclone.h" ]; then
    echo "librclone.so already built for $ABI at $ABI_OUT"
    cp -f "$ABI_OUT/lib/librclone.so" "$JNILIBS_OUT/librclone.so"
    continue
  fi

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

  if [ "$RCLONE_FULL_BACKENDS" != "1" ]; then
    python3 - "$RCLONE_SRC" << 'PY'
import re, sys
from pathlib import Path

src = Path(sys.argv[1])

# Keep the 24 most useful cloud, self-hosted, NAS, and virtual backends for Android
# (drops ~50 heavyweight enterprise SDKs: Oracle OCI, Azure, HDFS/Kerberos, IBM, Proton, Storj, Arrow, etc.)
KEEP_BACKENDS = {
    "alias", "b2", "box", "chunker", "combine", "compress", "crypt",
    "drive", "dropbox", "ftp", "googlephotos", "http", "koofr", "local",
    "mega", "memory", "onedrive", "pcloud", "s3", "sftp", "smb",
    "union", "webdav", "yandex",
}

backend_all = src / "backend/all/all.go"
if backend_all.is_file():
    lines = backend_all.read_text(encoding="utf-8").splitlines(keepends=True)
    kept, removed = 0, 0
    out = []
    pat = re.compile(r'^\s*_\s+"github\.com/rclone/rclone/backend/([^"]+)"')
    for line in lines:
        m = pat.match(line)
        if m:
            if m.group(1) in KEEP_BACKENDS:
                out.append(line)
                kept += 1
            else:
                removed += 1
        else:
            out.append(line)
    backend_all.write_text("".join(out), encoding="utf-8")
    print(f"Trimmed backend/all/all.go: kept {kept} backends, dropped {removed} enterprise/unused backends")

# Keep core RC commands, bisync, and serve (drop FUSE mount, CLI docs/autocomplete, selfupdate, test, ncdu)
DROP_CMDS = {
    "cmount", "genautocomplete", "gendocs", "mount", "mount2", "ncdu",
    "nfsmount", "selfupdate", "test",
}
cmd_all = src / "cmd/all/all.go"
if cmd_all.is_file():
    lines = cmd_all.read_text(encoding="utf-8").splitlines(keepends=True)
    removed = 0
    out = []
    pat = re.compile(r'^\s*_\s+"github\.com/rclone/rclone/cmd/([^"/]+)(?:/[^"]*)?"')
    for line in lines:
        m = pat.match(line)
        if m and m.group(1) in DROP_CMDS:
            removed += 1
        else:
            out.append(line)
    cmd_all.write_text("".join(out), encoding="utf-8")
    print(f"Trimmed cmd/all/all.go: dropped {removed} desktop-only CLI commands")
PY
  fi

  CC_BIN="${TOOLCHAIN}/bin/${TARGET_TRIPLE}${ANDROID_API}-clang"
  CXX_BIN="${TOOLCHAIN}/bin/${TARGET_TRIPLE}${ANDROID_API}-clang++"
  STRIP_BIN="${TOOLCHAIN}/bin/llvm-strip"
  if [ ! -x "$CC_BIN" ]; then
    echo "ERROR: NDK compiler not found: $CC_BIN" >&2
    exit 1
  fi

  mkdir -p "$ABI_OUT/lib" "$ABI_OUT/include"

  EXT_LDFLAGS="-Wl,-soname,librclone.so -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"

  echo "Building lean librclone.so ($RCLONE_VERSION) for $ABI (GOARCH=$GO_ARCH, API=$ANDROID_API)..."
  pushd "$RCLONE_SRC" >/dev/null
  CGO_ENABLED=1 \
  GOOS=android \
  GOARCH="$GO_ARCH" \
  CC="$CC_BIN" \
  CXX="$CXX_BIN" \
  AR="${TOOLCHAIN}/bin/llvm-ar" \
  CGO_CFLAGS="-O2 -fPIC" \
  CGO_LDFLAGS="$EXT_LDFLAGS" \
  go build \
    -buildmode=c-shared \
    -trimpath \
    -tags "noselfupdate" \
    -ldflags="-s -w -X github.com/rclone/rclone/fs.Version=${RCLONE_VERSION} -extldflags '${EXT_LDFLAGS}'" \
    -o "$ABI_OUT/lib/librclone.so" \
    ./librclone
  popd >/dev/null

  if [ -x "$STRIP_BIN" ]; then
    "$STRIP_BIN" --strip-debug "$ABI_OUT/lib/librclone.so"
  fi

  if [ -f "$ABI_OUT/lib/librclone.h" ]; then
    mv -f "$ABI_OUT/lib/librclone.h" "$ABI_OUT/include/librclone.h"
  fi

  if [ ! -f "$ABI_OUT/lib/librclone.so" ] || [ ! -f "$ABI_OUT/include/librclone.h" ]; then
    echo "ERROR: Expected outputs missing for $ABI in $ABI_OUT" >&2
    exit 1
  fi

  cp -f "$ABI_OUT/lib/librclone.so" "$JNILIBS_OUT/librclone.so"

  echo "Built librclone.so for $ABI -> $ABI_OUT/lib/librclone.so ($(stat -c '%s' "$ABI_OUT/lib/librclone.so" 2>/dev/null || wc -c < "$ABI_OUT/lib/librclone.so") bytes)"
done
