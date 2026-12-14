#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Replace CIRCT behavioral StorageArray modules with Anlogic BRAM READ_FIRST wrappers."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import shutil

SDP_RE = re.compile(
    r"reg\s+(?P<width>\[[0-9]+:0\]\s+)?Memory(?P<depth>\[0:[0-9]+\]);\s+"
    r"reg\s+_R0_en_d0;\s+"
    r"reg\s+(?:\[[0-9]+:0\]\s+)?_R0_addr_d0;\s+"
    r"always @\(posedge R0_clk\) begin\s+"
    r"_R0_en_d0 <= R0_en;\s+"
    r"_R0_addr_d0 <= R0_addr;\s+"
    r"end[^\n]*\n\s+"
    r"always @\(posedge W0_clk\) begin\s+"
    r"if \(W0_en\)\s+"
    r"Memory\[W0_addr\] <= W0_data;\s+"
    r"end[^\n]*\n\s+"
    r"assign R0_data = _R0_en_d0 \? Memory\[_R0_addr_d0\] : [0-9]+'bx;",
    re.MULTILINE,
)

SP_RE = re.compile(
    r"reg\s+(?P<width>\[[0-9]+:0\]\s+)?Memory(?P<depth>\[0:[0-9]+\]);\s+"
    r"reg\s+(?:\[[0-9]+:0\]\s+)?_RW0_raddr_d0;\s+"
    r"reg\s+_RW0_ren_d0;\s+"
    r"reg\s+_RW0_rmode_d0;\s+"
    r"always @\(posedge RW0_clk\) begin\s+"
    r"_RW0_raddr_d0 <= RW0_addr;\s+"
    r"_RW0_ren_d0 <= RW0_en;\s+"
    r"_RW0_rmode_d0 <= RW0_wmode;\s+"
    r"if \(RW0_en & RW0_wmode\)\s+"
    r"Memory\[RW0_addr\] <= RW0_wdata;\s+"
    r"end[^\n]*\n\s+"
    r"assign RW0_rdata = _RW0_ren_d0 & ~_RW0_rmode_d0 \? Memory\[_RW0_raddr_d0\] : [0-9]+'bx;",
    re.MULTILINE,
)


def replace_file(text: str, filename: str) -> tuple[str, dict | None]:
    m = SDP_RE.search(text)
    if m:
        w = (m.group("width") or "").strip()
        w_decl = f"{w} " if w else ""
        d = m.group("depth")
        repl = (
            f'(* syn_ramstyle = "block_ram" *) reg {w_decl}Memory{d};\n'
            f"  reg {w_decl}_R0_data_q;\n"
            f"  always @(posedge R0_clk) begin\n"
            f"    if (R0_en) _R0_data_q <= Memory[R0_addr];\n"
            f"  end\n"
            f"  always @(posedge W0_clk) begin\n"
            f"    if (W0_en) Memory[W0_addr] <= W0_data;\n"
            f"  end\n"
            f"  assign R0_data = _R0_data_q;"
        )
        return text[: m.start()] + repl + text[m.end() :], {"file": filename, "kind": "sdp"}
    m = SP_RE.search(text)
    if m:
        w = (m.group("width") or "").strip()
        w_decl = f"{w} " if w else ""
        d = m.group("depth")
        repl = (
            f'(* syn_ramstyle = "block_ram" *) reg {w_decl}Memory{d};\n'
            f"  reg {w_decl}_RW0_rdata_q;\n"
            f"  always @(posedge RW0_clk) begin\n"
            f"    if (RW0_en) begin\n"
            f"      if (RW0_wmode) Memory[RW0_addr] <= RW0_wdata;\n"
            f"      _RW0_rdata_q <= Memory[RW0_addr];\n"
            f"    end\n"
            f"  end\n"
            f"  assign RW0_rdata = _RW0_rdata_q;"
        )
        return text[: m.start()] + repl + text[m.end() :], {"file": filename, "kind": "sp"}
    return text, None


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    src_dir, dst_dir = args.input.resolve(), args.output.resolve()
    dst_dir.mkdir(parents=True, exist_ok=True)
    kept, replaced = [], []
    for raw in (src_dir / "filelist.f").read_text().splitlines():
        entry = raw.strip()
        if not entry or entry.startswith(("layers-", "ref_")) or entry.endswith("_DV.sv"):
            continue
        kept.append(entry)
        sf, df = src_dir / entry, dst_dir / entry
        df.parent.mkdir(parents=True, exist_ok=True)
        if sf.suffix == ".sv":
            nt, meta = replace_file(sf.read_text(), entry)
            df.write_text(nt)
            if meta:
                replaced.append(meta)
        else:
            shutil.copy2(sf, df)
    (dst_dir / "filelist.f").write_text("\n".join(kept) + "\n")
    (dst_dir / "anlogic_memory_manifest.json").write_text(
        json.dumps({"totalFiles": len(kept), "replacedCount": len(replaced), "replaced": replaced}, indent=2) + "\n"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
