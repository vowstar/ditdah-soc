#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Replace CIRCT StorageArray modules for UltraScale+ via deps/ditdah-a1/scripts/replace_memories_fpga.py."""

from __future__ import annotations

from pathlib import Path
import subprocess
import sys

REPO_ROOT = Path(__file__).resolve().parents[3]
A1_REPLACE = REPO_ROOT / "deps/ditdah-a1/scripts/replace_memories_fpga.py"


def main() -> int:
    if not A1_REPLACE.is_file():
        raise FileNotFoundError(
            f"Missing {A1_REPLACE}; initialize submodules with 'git submodule update --init'."
        )
    return subprocess.call([sys.executable, str(A1_REPLACE), *sys.argv[1:]])


if __name__ == "__main__":
    raise SystemExit(main())
