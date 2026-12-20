#!/usr/bin/env python3
"""Build the reproducible TXBot bridge ZIP from this directory.

Sorted entries + fixed timestamps, so two builds from the same
tree produce identical bytes. Usage:
  python3 scripts/package_zip.py [output.zip]
"""
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FIXED_DATE = (2026, 12, 20, 0, 0, 0)
SKIP_DIRS = {"__pycache__", ".venv", "inbox", "outbox"}
SKIP_SUFFIXES = (".pyc", ".enc", ".key", ".png")
SKIP_NAMES = {"config.toml", "pending.json", "master.key", "state.enc"}


def version() -> str:
    with open(os.path.join(ROOT, "VERSION"), encoding="utf-8") as fh:
        for line in fh:
            if line.startswith("bridge_version="):
                return line.strip().split("=", 1)[1]
    raise RuntimeError("VERSION file has no bridge_version")


def collect():
    entries = []
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for name in sorted(filenames):
            if name in SKIP_NAMES or name.endswith(SKIP_SUFFIXES):
                continue
            full = os.path.join(dirpath, name)
            rel = os.path.relpath(full, ROOT)
            entries.append((rel, full))
    return sorted(entries)


def build(out_path: str) -> str:
    top = "TuxunChat-TXBot-Bridge-%s" % version()
    with zipfile.ZipFile(out_path, "w", zipfile.ZIP_DEFLATED,
                         compresslevel=9) as zf:
        for rel, full in collect():
            info = zipfile.ZipInfo(top + "/" + rel.replace(os.sep, "/"),
                                   date_time=FIXED_DATE)
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            with open(full, "rb") as fh:
                zf.writestr(info, fh.read())
    return out_path


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
        os.getcwd(), "TuxunChat-TXBot-Bridge-%s.zip" % version())
    build(out)
    print(out)
