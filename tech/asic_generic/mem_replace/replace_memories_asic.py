#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Inventory CIRCT StorageArray modules for ASIC SRAM macro replacement."""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re

MEM_RE = re.compile(r"reg\s+(?:\[(?P<msb>[0-9]+):0\]\s+)?Memory\s*\[0:(?P<last>[0-9]+)\]\s*;")
MOD_RE = re.compile(r"(?m)^\s*module\s+([\w$]+)")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--manifest", type=Path, required=True)
    args = parser.parse_args()

    src_dir = args.input.resolve()
    pdk_dir = os.environ.get("TECH_PDK_DIR", "")
    lib_dir = os.environ.get("TECH_LIB_DIR", "")

    memories: list[dict] = []
    for raw in (src_dir / "filelist.f").read_text().splitlines():
        entry = raw.strip()
        if not entry or not entry.endswith(".sv"):
            continue
        text = (src_dir / entry).read_text()
        m = MEM_RE.search(text)
        if not m:
            continue
        mod = MOD_RE.search(text)
        width = int(m.group("msb")) + 1 if m.group("msb") else 1
        depth = int(m.group("last")) + 1
        kind = "sdp" if "R0_clk" in text and "W0_clk" in text else "sp"
        memories.append({
            "file": entry,
            "module": mod.group(1) if mod else Path(entry).stem,
            "kind": kind,
            "depth": depth,
            "width": width,
        })

    payload = {
        "techPdkConfigured": bool(pdk_dir),
        "techLibConfigured": bool(lib_dir),
        "memoryCount": len(memories),
        "memories": memories,
    }
    args.manifest.parent.mkdir(parents=True, exist_ok=True)
    args.manifest.write_text(json.dumps(payload, indent=2) + "\n")
    print(f"Inventoried {len(memories)} SRAM macros -> {args.manifest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
