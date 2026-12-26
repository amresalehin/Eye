#!/usr/bin/env bash
set -euo pipefail

# Bundles Phil Harvey's Image-ExifTool + minimal Perl core modules + Emre wrapper
# into app/src/main/assets/exiftool_bundle.zip.

EXIFTOOL_VERSION="${EXIFTOOL_VERSION:-13.69}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WORK_DIR="$ROOT_DIR/third_party/exiftool-src"
PERL_LIB_SRC="${1:-$ROOT_DIR/third_party/perl-android/arm64-v8a/perl-lib}"
OUT_ZIP="$ROOT_DIR/app/src/main/assets/exiftool_bundle.zip"

mkdir -p "$WORK_DIR" "$(dirname "$OUT_ZIP")"

TARBALL="Image-ExifTool-${EXIFTOOL_VERSION}.tar.gz"
if [ ! -f "$WORK_DIR/$TARBALL" ]; then
  echo "Downloading Image-ExifTool $EXIFTOOL_VERSION..."
  curl --retry 3 --retry-delay 2 -fsSL "https://downloads.sourceforge.net/project/exiftool/${TARBALL}" -o "$WORK_DIR/$TARBALL" \
    || curl --retry 3 --retry-delay 2 -fsSL "https://sourceforge.net/projects/exiftool/files/${TARBALL}/download" -o "$WORK_DIR/$TARBALL" \
    || curl --retry 3 --retry-delay 2 -fsSL "https://github.com/exiftool/exiftool/archive/refs/tags/${EXIFTOOL_VERSION}.tar.gz" -o "$WORK_DIR/$TARBALL"
fi

STAGE="$WORK_DIR/stage"
rm -rf "$STAGE"
mkdir -p "$STAGE/lib"

tar -xzf "$WORK_DIR/$TARBALL" -C "$WORK_DIR"
EXIFTOOL_SCRIPT=""
if [ -f "$WORK_DIR/exiftool" ]; then
  EXIFTOOL_SCRIPT="$WORK_DIR/exiftool"
else
  EXIFTOOL_SCRIPT="$(find "$WORK_DIR" -mindepth 2 -maxdepth 5 -type f -name "exiftool" -print -quit)"
fi
if [ -z "$EXIFTOOL_SCRIPT" ]; then
  echo "ERROR: ExifTool launcher not found after extracting $TARBALL. Archive entries:" >&2
  tar -tzf "$WORK_DIR/$TARBALL" | head -n 25 >&2 || true
  exit 1
fi
EXIF_DIR="$(dirname "$EXIFTOOL_SCRIPT")"
if [ ! -d "$EXIF_DIR/lib/Image" ] || [ ! -d "$EXIF_DIR/lib/File" ]; then
  echo "ERROR: ExifTool library directories missing under $EXIF_DIR" >&2
  exit 1
fi
cp "$EXIF_DIR/exiftool" "$STAGE/exiftool"
cp -r "$EXIF_DIR/lib/Image" "$STAGE/lib/"
cp -r "$EXIF_DIR/lib/File" "$STAGE/lib/"

# Copy essential Perl core .pm modules from cross-compiled perl-lib if available
if [ -d "$PERL_LIB_SRC" ]; then
  CORE_MODULES=(
    "AutoLoader.pm"
    "Carp.pm"
    "Carp"
    "Config.pm"
    "Config_heavy.pl"
    "Config_git.pl"
    "Cwd.pm"
    "DynaLoader.pm"
    "Encode.pm"
    "Encode"
    "Errno.pm"
    "Exporter.pm"
    "Exporter"
    "Fcntl.pm"
    "File/Basename.pm"
    "File/Copy.pm"
    "File/Glob.pm"
    "File/Path.pm"
    "File/Spec.pm"
    "File/Spec"
    "File/Temp.pm"
    "Getopt"
    "IO.pm"
    "IO"
    "List"
    "POSIX.pm"
    "Scalar"
    "SelectSaver.pm"
    "Symbol.pm"
    "Time/Local.pm"
    "Time/HiRes.pm"
    "XSLoader.pm"
    "base.pm"
    "bytes.pm"
    "constant.pm"
    "integer.pm"
    "overload.pm"
    "overloading.pm"
    "parent.pm"
    "re.pm"
    "strict.pm"
    "utf8.pm"
    "vars.pm"
    "warnings.pm"
    "warnings"
  )
  for mod in "${CORE_MODULES[@]}"; do
    if [ -e "$PERL_LIB_SRC/$mod" ]; then
      mkdir -p "$STAGE/lib/$(dirname "$mod")"
      cp -r "$PERL_LIB_SRC/$mod" "$STAGE/lib/$mod"
    fi
  done
fi

# Strip POD documentation to keep APK size compact
find "$STAGE" -type f -name "*.pod" -delete

# Write the in-process PerlIO capture wrapper
cat > "$STAGE/exiftool_entry.pl" << 'PERL_EOF'
package EmreCapture;
sub TIEHANDLE {
    my ($cls, $fh) = @_;
    return bless \$fh, $cls;
}
sub PRINT {
    my $self = shift;
    print {$$self} @_;
}
sub PRINTF {
    my $self = shift;
    my $fmt = shift;
    printf {$$self} $fmt, @_;
}
sub WRITE {
    my ($self, $buf, $len, $offset) = @_;
    return syswrite($$self, $buf, $len, $offset || 0);
}
sub BINMODE {
    return 1;
}
sub FILENO {
    my $self = shift;
    return fileno($$self);
}
sub CLOSE {
    return 1;
}

package main;
use strict;
use warnings;

my ($out_path, $err_path, $exiftool_script, $arg_file) = splice(@ARGV, 0, 4);
open(my $out_fh, ">:raw", $out_path) or die "Cannot open stdout capture: $!";
open(my $err_fh, ">:raw", $err_path) or die "Cannot open stderr capture: $!";

tie *STDOUT, 'EmreCapture', $out_fh;
tie *STDERR, 'EmreCapture', $err_fh;

@ARGV = ('-@', $arg_file);
do $exiftool_script;
if ($@) {
    print $err_fh $@;
    exit(1);
}
exit(0);
PERL_EOF

rm -f "$OUT_ZIP"
(cd "$STAGE" && python3 -c "
import zipfile, os
with zipfile.ZipFile('$OUT_ZIP', 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
    for root, _, files in os.walk('.'):
        for f in sorted(files):
            full = os.path.join(root, f)
            rel = os.path.relpath(full, '.')
            zf.write(full, rel)
")

echo "Bundled ExifTool $EXIFTOOL_VERSION -> $OUT_ZIP ($(stat -c '%s' "$OUT_ZIP") bytes)"
