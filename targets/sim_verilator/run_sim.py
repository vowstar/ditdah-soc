#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Build and run Verilator simulations directly from Syntheke-generated build/<design>/rtl/filelist.f."""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import subprocess
import time

REPO_ROOT = Path(__file__).resolve().parents[2]

DESIGN_META = {
    "single_a1": ("DitDahSocSingleA1", "SOC_SINGLE_A1"),
    "single_a3": ("DitDahSocSingleA3", "SOC_SINGLE_A3"),
    "single_e1": ("DitDahSocSingleE1", "SOC_SINGLE_E1"),
    "single_e2": ("DitDahSocSingleE2", "SOC_SINGLE_E2"),
    "hetero_a1_e1_e2": ("DitDahSocHeteroA1E1E2", "SOC_HETERO_A1_E1_E2"),
    "hetero_a3_a1_e1_e2": ("DitDahSocHeteroA3A1E1E2", "SOC_HETERO_A3_A1_E1_E2"),
}


def read_filelist(rtl_dir: Path) -> list[Path]:
    fl = rtl_dir / "filelist.f"
    if not fl.is_file():
        raise FileNotFoundError(
            f"Missing {fl}; run 'ditdah-soc-elaborate --design <name> --output build/<name>' first."
        )
    out: list[Path] = []
    for raw in fl.read_text().splitlines():
        entry = raw.strip()
        if not entry or entry.startswith(("layers-", "ref_")) or entry.endswith("_DV.sv") or "_Formal" in entry:
            continue
        p = rtl_dir / entry
        if p.suffix in (".sv", ".v"):
            out.append(p)
    return out


def generate_sram_preload_header(root_header: Path, out_header: Path) -> bool:
    text = root_header.read_text()
    has_jtag = ("jtag_tck" in text) or ("e1Jtag_tck" in text)
    # Match Verilator public StorageArray byte-lane Memory members
    lane_pat = re.compile(
        r"VlUnpacked<(?:::)?CData(?:/\*[^*]*\*/)?,\s*(\d+)>\s+([A-Za-z0-9_]*sram32_lane([0-3])_ext__DOT__Memory)\s*;"
    )
    e1_lanes: dict[int, tuple[str, int]] = {}
    e2_lanes: dict[int, tuple[str, int]] = {}
    for m in lane_pat.finditer(text):
        depth = int(m.group(1))
        member = m.group(2)
        lane = int(m.group(3))
        if "e2_sram" in member or "mcu_e2" in member:
            e2_lanes[lane] = (member, depth)
        elif "e1_sram" in member or "mcu_e1" in member:
            e1_lanes[lane] = (member, depth)
        else:
            e1_lanes[lane] = (member, depth)

    def emit_fn(name: str, lanes: dict[int, tuple[str, int]]) -> str:
        if len(lanes) != 4:
            return f"template <typename T> inline void {name}(T*, const uint8_t*, size_t) {{}}\n"
        lines = [
            f"template <typename T> inline void {name}(T* top, const uint8_t* data, size_t len) {{",
            "    auto* r = top->rootp;",
            f"    const size_t max_bytes = {lanes[0][1]}u * 4u;",
            "    const size_t n = len < max_bytes ? len : max_bytes;",
            "    for (size_t i = 0; i < n; ++i) {",
            "        const size_t w = i >> 2;",
            "        switch (i & 3u) {",
            f"            case 0: r->{lanes[0][0]}[w] = data[i]; break;",
            f"            case 1: r->{lanes[1][0]}[w] = data[i]; break;",
            f"            case 2: r->{lanes[2][0]}[w] = data[i]; break;",
            f"            case 3: r->{lanes[3][0]}[w] = data[i]; break;",
            "        }",
            "    }",
            "}",
        ]
        return "\n".join(lines) + "\n"

    body = [
        "#pragma once",
        "#include <cstddef>",
        "#include <cstdint>",
    ]
    if has_jtag:
        body.append("#define HAS_E1_JTAG 1")
    body.append(emit_fn("preload_e1_sram", e1_lanes))
    body.append(emit_fn("preload_e2_sram", e2_lanes))
    out_header.write_text("\n".join(body) + "\n")
    return has_jtag


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--design", choices=list(DESIGN_META.keys()), required=True)
    parser.add_argument("--rtl-dir", type=Path, default=None)
    parser.add_argument("--a1-bin", type=Path)
    parser.add_argument("--a3-bin", type=Path)
    parser.add_argument("--rom-bin", type=Path)
    parser.add_argument("--a3-rom-bin", type=Path)
    parser.add_argument("--e1-bin", type=Path)
    parser.add_argument("--e2-bin", type=Path)
    parser.add_argument("--expect-uart0", default="")
    parser.add_argument("--expect-uart1", default="")
    parser.add_argument("--expect-uart2", default="")
    parser.add_argument("--expect-uart3", default="")
    parser.add_argument("--max-cycles", type=int, default=600000)
    parser.add_argument("--jobs", type=int, default=4)
    parser.add_argument("--build-only", action="store_true")
    args = parser.parse_args()

    top_mod, macro = DESIGN_META[args.design]
    rtl_dir = (args.rtl_dir or (REPO_ROOT / "build" / args.design / "rtl")).resolve()
    sv_files = read_filelist(rtl_dir)
    out_dir = REPO_ROOT / "build" / "sim_verilator" / args.design
    out_dir.mkdir(parents=True, exist_ok=True)
    exe = out_dir / f"V{top_mod}"

    t0 = time.monotonic()
    vlt_cfg = out_dir / "sram_public.vlt"
    vlt_cfg.write_text(
        "`verilator_config\n"
        'public_flat_rw -module "sram32_lane*" -var "Memory"\n'
    )
    # Run Verilator once (C++ + makefile generation), then emit sram_preload.h and compile
    verilate_cmd = [
        "verilator",
        "--cc",
        "--exe",
        "--output-groups", "16",
        "-O2",
        "-Wno-fatal",
        "-Wno-UNOPTFLAT",
        "-Wno-WIDTHEXPAND",
        "-Wno-WIDTHTRUNC",
        "-Wno-UNUSEDSIGNAL",
        "-Wno-UNUSEDPARAM",
        "-Wno-PINCONNECTEMPTY",
        "-Wno-CASEINCOMPLETE",
        "-Wno-GENUNNAMED",
        "-Wno-VARHIDDEN",
        "--top-module", top_mod,
        "--Mdir", str(out_dir),
        "-CFLAGS", f"-O1 -D{macro} -I{out_dir}",
        str(vlt_cfg),
        str(REPO_ROOT / "targets/sim_verilator/sim_main.cpp"),
        *[str(p) for p in sv_files],
    ]
    subprocess.run(verilate_cmd, check=True)

    # Emit SRAM preload header from Verilated root layout, then build executable
    root_hdr = out_dir / f"V{top_mod}___024root.h"
    generate_sram_preload_header(root_hdr, out_dir / "sram_preload.h")

    build_cmd = [
        "make",
        "-C", str(out_dir),
        "-f", f"V{top_mod}.mk",
        "-j", str(args.jobs),
        "OPT_FAST=-O1",
        "OPT_SLOW=-O0",
        f"V{top_mod}",
    ]
    subprocess.run(build_cmd, check=True)
    t_build = time.monotonic() - t0
    print(f"[sim] Built {args.design} ({top_mod}) in {t_build:.2f}s -> {exe}")
    if args.build_only:
        return 0

    run_cmd = [str(exe), "--max-cycles", str(args.max_cycles)]
    if args.a1_bin:
        run_cmd += ["--a1-bin", str(args.a1_bin.resolve())]
    if args.a3_bin:
        run_cmd += ["--a3-bin", str(args.a3_bin.resolve())]
    if args.rom_bin:
        run_cmd += ["--rom-bin", str(args.rom_bin.resolve())]
    if args.a3_rom_bin:
        run_cmd += ["--a3-rom-bin", str(args.a3_rom_bin.resolve())]
    if args.e1_bin:
        run_cmd += ["--e1-bin", str(args.e1_bin.resolve())]
    if args.e2_bin:
        run_cmd += ["--e2-bin", str(args.e2_bin.resolve())]
    if args.expect_uart0:
        run_cmd += ["--expect-uart0", args.expect_uart0]
    if args.expect_uart1:
        run_cmd += ["--expect-uart1", args.expect_uart1]
    if args.expect_uart2:
        run_cmd += ["--expect-uart2", args.expect_uart2]
    if args.expect_uart3:
        run_cmd += ["--expect-uart3", args.expect_uart3]

    t1 = time.monotonic()
    subprocess.run(run_cmd, check=True)
    t_sim = time.monotonic() - t1
    print(f"[sim] Ran {args.design} in {t_sim:.2f}s (PASS)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
