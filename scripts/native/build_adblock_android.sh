#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles Brave's adblock-rust JNI bridge (libemre_adblock.so) for Android ABIs
# using Rust + Android NDK Clang with 16KB ELF page alignment and full symbol stripping.
#
# Output layout:
#   third_party/brave-adblock-android/<abi>/lib/libemre_adblock.so
#   app/src/main/jniLibs/<abi>/libemre_adblock.so
#
# Usage: bash scripts/native/build_adblock_android.sh [arm64-v8a|x86_64|arm64-v8a,x86_64]

ANDROID_API="${ANDROID_API:-26}"
TARGET_ABIS="${1:-${TARGET_ABIS:-arm64-v8a}}"

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CRATE_DIR="$ROOT_DIR/app/src/main/rust/emre-adblock-jni"
OUT_BASE="$ROOT_DIR/third_party/brave-adblock-android"
JNILIBS_BASE="$ROOT_DIR/app/src/main/jniLibs"

if ! command -v cargo >/dev/null 2>&1; then
  echo "ERROR: Rust toolchain (cargo) is required to build libemre_adblock.so." >&2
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
case "$HOST_OS" in
  linux)  PREBUILT_TAG="linux-x86_64" ;;
  darwin) PREBUILT_TAG="darwin-x86_64" ;;
  *)
    echo "ERROR: Unsupported host OS for NDK prebuilt toolchain: $HOST_OS" >&2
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

LLVM_STRIP="$TOOLCHAIN/bin/llvm-strip"
mkdir -p "$OUT_BASE"

echo "Using Rust: $(rustc --version)"

IFS=',' read -ra ABI_LIST <<< "$TARGET_ABIS"
for ABI in "${ABI_LIST[@]}"; do
  ABI="$(echo "$ABI" | xargs)"
  [ -n "$ABI" ] || continue

  case "$ABI" in
    arm64-v8a)
      RUST_TARGET="aarch64-linux-android"
      CARGO_TARGET_ENV="AARCH64_LINUX_ANDROID"
      CLANG_PREFIX="aarch64-linux-android${ANDROID_API}"
      ;;
    x86_64)
      RUST_TARGET="x86_64-linux-android"
      CARGO_TARGET_ENV="X86_64_LINUX_ANDROID"
      CLANG_PREFIX="x86_64-linux-android${ANDROID_API}"
      ;;
    *)
      echo "Unsupported ABI: $ABI" >&2
      exit 1
      ;;
  esac

  ABI_OUT="$OUT_BASE/$ABI/lib"
  JNILIBS_OUT="$JNILIBS_BASE/$ABI"
  mkdir -p "$ABI_OUT" "$JNILIBS_OUT"

  if [ -f "$ABI_OUT/libemre_adblock.so" ]; then
    echo "libemre_adblock.so already built for $ABI at $ABI_OUT"
    cp -f "$ABI_OUT/libemre_adblock.so" "$JNILIBS_OUT/libemre_adblock.so"
    continue
  fi

  LINKER="$TOOLCHAIN/bin/${CLANG_PREFIX}-clang"
  AR_TOOL="$TOOLCHAIN/bin/llvm-ar"
  if [ ! -x "$LINKER" ]; then
    echo "ERROR: NDK linker not found: $LINKER" >&2
    exit 1
  fi

  echo "Building Brave adblock-rust JNI for $ABI ($RUST_TARGET)..."
  env     "CARGO_TARGET_${CARGO_TARGET_ENV}_LINKER=$LINKER"     "CARGO_TARGET_${CARGO_TARGET_ENV}_AR=$AR_TOOL"     "CC_${RUST_TARGET//-/_}=$LINKER"     "AR_${RUST_TARGET//-/_}=$AR_TOOL"     RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384 -C link-arg=-Wl,--strip-debug"     cargo build       --manifest-path "$CRATE_DIR/Cargo.toml"       --release       --target "$RUST_TARGET"

  BUILT_SO="$CRATE_DIR/target/$RUST_TARGET/release/libemre_adblock.so"
  if [ ! -f "$BUILT_SO" ]; then
    echo "ERROR: Expected built shared library not found: $BUILT_SO" >&2
    exit 1
  fi

  cp -f "$BUILT_SO" "$ABI_OUT/libemre_adblock.so"
  if [ -x "$LLVM_STRIP" ]; then
    "$LLVM_STRIP" --strip-all "$ABI_OUT/libemre_adblock.so"
  fi
  cp -f "$ABI_OUT/libemre_adblock.so" "$JNILIBS_OUT/libemre_adblock.so"
  echo "Built $JNILIBS_OUT/libemre_adblock.so ($(stat -c '%s' "$JNILIBS_OUT/libemre_adblock.so" 2>/dev/null || wc -c < "$JNILIBS_OUT/libemre_adblock.so") bytes)"
done
