#!/usr/bin/env python3
"""Patch Perl 5.40 locale conditionals that rely on GNU-only nl_langinfo items.

Bionic provides POSIX nl_langinfo(), but not the glibc-specific _NL_* category
constants used by these optional Perl locale extensions. Keep Perl's standard
locale handling and bypass only those unsupported category branches.
"""
from pathlib import Path
import sys


def replace_once(source: str, old: str, new: str) -> str:
    count = source.count(old)
    if count != 1:
        raise SystemExit(
            f"Expected exactly one match for {old.strip()!r}, found {count}; "
            "refusing to patch an unexpected Perl source layout."
        )
    return source.replace(old, new, 1)


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("Usage: patch_perl_android_bionic.py <perl-source>/locale.c")

    path = Path(sys.argv[1])
    if not path.is_file():
        raise SystemExit(f"Perl locale source not found: {path}")

    source = path.read_text(encoding="utf-8")
    replacements = (
        (
            "#  if defined(USE_LOCALE_MEASUREMENT)\n",
            "#  if defined(USE_LOCALE_MEASUREMENT) && ! defined(__BIONIC__)\n",
        ),
        (
            "#  if defined(USE_LOCALE_ADDRESS) || defined(USE_LOCALE_PAPER)\n",
            "#  if (defined(USE_LOCALE_ADDRESS) || defined(USE_LOCALE_PAPER)) && ! defined(__BIONIC__)\n",
        ),
        (
            "#  if ! defined(HAS_SOME_LANGINFO) || ! LC_ADDRESS_AVAIL_\n",
            "#  if ! defined(__BIONIC__) && (! defined(HAS_SOME_LANGINFO) || ! LC_ADDRESS_AVAIL_)\n",
        ),
        (
            "#  if ! defined(HAS_SOME_LANGINFO) || ! LC_IDENTIFICATION_AVAIL_\n",
            "#  if ! defined(__BIONIC__) && (! defined(HAS_SOME_LANGINFO) || ! LC_IDENTIFICATION_AVAIL_)\n",
        ),
        (
            "#  if ! defined(HAS_SOME_LANGINFO) || ! LC_MEASUREMENT_AVAIL_\n",
            "#  if ! defined(__BIONIC__) && (! defined(HAS_SOME_LANGINFO) || ! LC_MEASUREMENT_AVAIL_)\n",
        ),
        (
            "#  if ! defined(HAS_SOME_LANGINFO) || ! LC_NAME_AVAIL_\n",
            "#  if ! defined(__BIONIC__) && (! defined(HAS_SOME_LANGINFO) || ! LC_NAME_AVAIL_)\n",
        ),
        (
            "#  if ! defined(HAS_SOME_LANGINFO) || ! LC_PAPER_AVAIL_\n",
            "#  if ! defined(__BIONIC__) && (! defined(HAS_SOME_LANGINFO) || ! LC_PAPER_AVAIL_)\n",
        ),
        (
            "#  if ! defined(HAS_SOME_LANGINFO) || ! LC_TELEPHONE_AVAIL_\n",
            "#  if ! defined(__BIONIC__) && (! defined(HAS_SOME_LANGINFO) || ! LC_TELEPHONE_AVAIL_)\n",
        ),
    )

    for old, new in replacements:
        source = replace_once(source, old, new)

    path.chmod(path.stat().st_mode | 0o200)
    path.write_text(source, encoding="utf-8")
    print("Applied Android Bionic guards to Perl GNU-only locale categories.")


if __name__ == "__main__":
    main()
