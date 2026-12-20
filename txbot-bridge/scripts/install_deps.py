#!/usr/bin/env python3
"""Install locked dependencies into the current environment.

Recommended: create a venv first (see README-FOR-AI.md), then run
this with the venv python. Fails honestly when offline.
"""
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def main():
    req = os.path.join(ROOT, "requirements.txt")
    print("Installing dependencies from %s ..." % req)
    proc = subprocess.run(
        [sys.executable, "-m", "pip", "install", "-r", req])
    if proc.returncode != 0:
        print("Dependency install failed. Check network access and "
              "that pip is available, then retry.", file=sys.stderr)
        return proc.returncode
    print("Dependencies installed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
