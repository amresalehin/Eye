#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles minimal static libperl.a for Android ABIs using perl-cross + Android NDK.
# Usage: bash scripts/native/build_perl_android.sh [arm64-v8a|x86_64]

PERL_VERSION="${PERL_VERSION:-5.40.0}"
PERL_CROSS_VERSION="${PERL_CROSS_VERSION:-1.6}"
ANDROID_API="${ANDROID_API:-26}"
TARGET_ABIS="${1:-${TARGET_ABIS:-arm64-v8a}}"

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WORK_DIR="$ROOT_DIR/third_party/perl-src"
OUT_BASE="$ROOT_DIR/third_party/perl-android"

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

TOOLCHAIN="$NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64"
if [ ! -d "$TOOLCHAIN" ]; then
  echo "ERROR: NDK LLVM toolchain not found at $TOOLCHAIN" >&2
  exit 1
fi

mkdir -p "$WORK_DIR" "$OUT_BASE"

PERL_TAR="perl-${PERL_VERSION}.tar.gz"
CROSS_TAR="perl-cross-${PERL_CROSS_VERSION}.tar.gz"

if [ ! -f "$WORK_DIR/$PERL_TAR" ]; then
  echo "Downloading Perl $PERL_VERSION..."
  curl -fsSL "https://www.cpan.org/src/5.0/${PERL_TAR}" -o "$WORK_DIR/$PERL_TAR"
fi
if [ ! -f "$WORK_DIR/$CROSS_TAR" ]; then
  echo "Downloading perl-cross $PERL_CROSS_VERSION..."
  curl -fsSL "https://github.com/arsv/perl-cross/releases/download/${PERL_CROSS_VERSION}/${CROSS_TAR}" -o "$WORK_DIR/$CROSS_TAR"
fi

IFS=',' read -ra ABI_LIST <<< "$TARGET_ABIS"
for ABI in "${ABI_LIST[@]}"; do
  ABI="$(echo "$ABI" | xargs)"
  [ -n "$ABI" ] || continue

  case "$ABI" in
    arm64-v8a)
      TARGET_TRIPLE="aarch64-linux-android"
      ;;
    x86_64)
      TARGET_TRIPLE="x86_64-linux-android"
      ;;
    *)
      echo "Unsupported ABI: $ABI" >&2
      exit 1
      ;;
  esac

  ABI_OUT="$OUT_BASE/$ABI"
  if [ -f "$ABI_OUT/lib/libperl.a" ] && [ -f "$ABI_OUT/include/perl.h" ]; then
    echo "libperl.a already built for $ABI at $ABI_OUT"
    continue
  fi

  BUILD_SRC="$WORK_DIR/build-$ABI"
  rm -rf "$BUILD_SRC"
  mkdir -p "$BUILD_SRC"
  tar -xzf "$WORK_DIR/$PERL_TAR" -C "$BUILD_SRC" --strip-components=1
  tar -xzf "$WORK_DIR/$CROSS_TAR" -C "$BUILD_SRC" --strip-components=1

  SYSROOT="${TOOLCHAIN}/sysroot"
  export PATH="$TOOLCHAIN/bin:$PATH"
  export CC="${TOOLCHAIN}/bin/${TARGET_TRIPLE}${ANDROID_API}-clang"
  export CXX="${TOOLCHAIN}/bin/${TARGET_TRIPLE}${ANDROID_API}-clang++"
  export AR="${TOOLCHAIN}/bin/llvm-ar"
  export RANLIB="${TOOLCHAIN}/bin/llvm-ranlib"
  export NM="${TOOLCHAIN}/bin/llvm-nm"
  export READELF="${TOOLCHAIN}/bin/llvm-readelf"
  export OBJDUMP="${TOOLCHAIN}/bin/llvm-objdump"
  export STRIP="${TOOLCHAIN}/bin/llvm-strip"
  export CFLAGS="-O2 -fPIC -D_DEFAULT_SOURCE -D_BSD_SOURCE"
  export LDFLAGS="-Wl,-z,max-page-size=16384"

  pushd "$BUILD_SRC" >/dev/null
  ./configure \
    --target="$TARGET_TRIPLE" \
    --sysroot="$SYSROOT" \
    --prefix="/data/local/tmp/perl" \
    -Dcc="$CC" \
    -Dar="$AR" \
    -Dnm="$NM" \
    -Dranlib="$RANLIB" \
    -Dreadelf="$READELF" \
    --with-objdump="$OBJDUMP" \
    -Dbyteorder=12345678 \
    -Duseshrplib=false \
    -Uuseithreads \
    -Uusemultiplicity \
    -Dstatic_ext="Fcntl File/Glob IO POSIX Encode Time/HiRes" \
    -Ddisable_ext="B DB_File Devel/Peek GDBM_File NDBM_File ODBM_File Opcode PerlIO/mmap PerlIO/via SDBM_File Sys/Hostname Sys/Syslog Thread threads threads/shared Tie/Hash/NamedCapture Unicode/Collate Unicode/Normalize I18N/Langinfo Time/Piece"

  make crosspatch
  patch -p1 --forward -i "$ROOT_DIR/scripts/native/patches/perl-android-bionic-locale.patch"
  python3 "$ROOT_DIR/scripts/native/patch_perl_android_bionic.py" "$BUILD_SRC/locale.c"
  make -j"$(nproc)" libperl.a
  make -j"$(nproc)" dynaloader
  make -j"$(nproc)" nonxs_ext || true
  make -j"$(nproc)" extensions || true

  mkdir -p "$ABI_OUT/lib" "$ABI_OUT/include" "$ABI_OUT/perl-lib"
  cp libperl.a "$ABI_OUT/lib/libperl.a"
  if [ -f "ext/DynaLoader/DynaLoader.o" ]; then
    "$AR" rcs "$ABI_OUT/lib/libperl.a" ext/DynaLoader/DynaLoader.o
  fi
  cp ./*.h "$ABI_OUT/include/"
  if [ -d "lib" ]; then
    cp -r lib/* "$ABI_OUT/perl-lib/"
  fi
  popd >/dev/null

  echo "Built libperl.a for $ABI -> $ABI_OUT/lib/libperl.a ($(stat -c '%s' "$ABI_OUT/lib/libperl.a") bytes)"
done
