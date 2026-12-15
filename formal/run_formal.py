#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Open-source SBY (yosys-slang) prove, cover, and RTL negative mutation runner for DitDah-SoC."""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from time import monotonic

REPO_ROOT = Path(__file__).resolve().parent.parent

SYNC_RESET_SV = """\
module ditdah_soc_formal_sync_reset (
    input logic clock,
    input logic reset
);
    reg f_init = 1'b1;
    always @(posedge clock) begin
        f_init <= 1'b0;
        if (f_init) assume (reset);
        else assume (!reset);
    end
endmodule
"""


def default_engine() -> str:
    if shutil.which("bitwuzla"):
        return "smtbmc bitwuzla"
    return "smtbmc z3"


def formal_jobs() -> int:
    raw = os.environ.get("FORMAL_JOBS", "4")
    try:
        return max(1, min(8, int(raw)))
    except ValueError:
        return 4


def mutate_once(sv_text: str, pattern: str, replacement: str, desc: str) -> str:
    new_text, count = re.subn(pattern, replacement, sv_text, count=1)
    if count != 1 or new_text == sv_text:
        raise RuntimeError(f"Mutation '{desc}' did not match uniquely (count={count})")
    return new_text


IP_SPECS: list[dict] = [
    {
        "name": "DitDahAxiLiteXbar32",
        "top": "DitDahAxiLiteXbar32",
        "rtl_extra": [],
        "prove_depth": 12,
        "cover_depth": 12,
        "mut_depth": 8,
        "mut_file": "DitDahAxiLiteXbar32.sv",
        "mut_desc": "duplicate_clint_aw_valid",
        "mut_pattern": r"wire\s+clint_aw_valid_0\s*=\s*[^;]+;",
        "mut_replacement": "wire clint_aw_valid_0 = sram_aw_valid_0;",
    },
    {
        "name": "DitDahAxiLiteToAxi4Bridge",
        "top": "DitDahAxiLiteToAxi4Bridge",
        "rtl_extra": [],
        "prove_depth": 12,
        "cover_depth": 12,
        "mut_depth": 8,
        "mut_file": "DitDahAxiLiteToAxi4Bridge.sv",
        "mut_desc": "corrupt_inactive_lane_strb",
        "mut_pattern": r"wire\s+\[7:0\]\s+axi_w_bits_strb_0\s*=\s*[\s\S]*?;",
        "mut_replacement": "wire [7:0] axi_w_bits_strb_0 = 8'hFF;",
    },
    {
        "name": "DitDahAxiLiteSram32",
        "top": "DitDahAxiLiteSram32",
        "rtl_extra": ["sram32_lane_32768x8.sv"],
        "prove_depth": 12,
        "cover_depth": 12,
        "mut_depth": 8,
        "mut_file": "DitDahAxiLiteSram32.sv",
        "mut_desc": "force_ar_ready_high",
        "mut_pattern": r"wire\s+axi_ar_ready_0\s*=\s*[^;]+;",
        "mut_replacement": "wire axi_ar_ready_0 = 1'h1;",
    },
    {
        "name": "DitDahBootRom",
        "top": "DitDahBootRom",
        "rtl_extra": [],
        "prove_depth": 12,
        "cover_depth": 12,
        "mut_depth": 8,
        "mut_file": "DitDahBootRom.sv",
        "mut_desc": "drop_bvalid_aw_ready_guard",
        "mut_pattern": r"wire\s+axi_aw_ready_0\s*=\s*[^;]+;",
        "mut_replacement": "wire axi_aw_ready_0 = ~awCaptured;",
    },
    {
        "name": "DitDahClintTimer32",
        "top": "DitDahClintTimer32",
        "rtl_extra": [],
        "prove_depth": 12,
        "cover_depth": 12,
        "mut_depth": 8,
        "mut_file": "DitDahClintTimer32.sv",
        "mut_desc": "force_mtip_low",
        "mut_pattern": r"wire\s+mtip_lines_0\s*=\s*[^;]+;",
        "mut_replacement": "wire mtip_lines_0 = 1'h0;",
    },
    {
        "name": "DitDahUartRxTap",
        "top": "DitDahUartRxTap",
        "rtl_extra": [],
        "prove_depth": 12,
        "cover_depth": 48,
        "mut_depth": 8,
        "mut_file": "DitDahUartRxTap.sv",
        "mut_desc": "stuck_byte_valid_pulse",
        "mut_pattern": r"byteValid\s*<=\s*~[^;]+;",
        "mut_replacement": "byteValid <= 1'h1;",
    },
    {
        "name": "DitDahUartBridge",
        "top": "DitDahUartBridge",
        "rtl_extra": [],
        "prove_depth": 12,
        "cover_depth": 72,
        "mut_depth": 8,
        "mut_file": "DitDahUartBridge.sv",
        "mut_desc": "corrupt_ch0_cnt_step",
        "mut_pattern": r"ch0Cnt\s*<=\s*ch0Cnt\s*\+\s*7'h1\s*;",
        "mut_replacement": "ch0Cnt <= ch0Cnt + 7'h2;",
    },
    {
        "name": "DitDahSocTimebase",
        "top": "DitDahSocTimebase",
        "rtl_extra": [],
        "prove_depth": 12,
        "cover_depth": 45,
        "mut_depth": 8,
        "mut_file": "DitDahSocTimebase.sv",
        "mut_desc": "stuck_tick_high",
        "mut_pattern": r"tick\s*<=\s*_GEN[^;]+;",
        "mut_replacement": "tick <= 1'h1;",
    },
    {
        "name": "DitDahA1SocAxiRouter",
        "top": "DitDahA1SocAxiRouter",
        "rtl_extra": [],
        "prove_depth": 12,
        "cover_depth": 16,
        "mut_depth": 8,
        "mut_file": "DitDahA1SocAxiRouter.sv",
        "mut_desc": "duplicate_uart_aw_valid",
        "mut_pattern": r"wire\s+uart_aw_valid_0\s*=\s*[^;]+;",
        "mut_replacement": "wire uart_aw_valid_0 = mem_aw_valid_0;",
    },
]


def collect_unit_formal(formal_dir: Path, top: str, suffixes: tuple[str, ...]) -> tuple[list[Path], list[Path]]:
    sv_inputs: list[Path] = []
    extra_headers: list[Path] = []
    parent_hdr = formal_dir / f"layers-{top}-Formal.sv"
    if parent_hdr.is_file():
        extra_headers.append(parent_hdr)
    for suf in suffixes:
        mod_sv = formal_dir / f"{top}_Formal_{suf}.sv"
        layer_sv = formal_dir / f"layers-{top}-Formal-{suf}.sv"
        if mod_sv.is_file():
            sv_inputs.append(mod_sv)
            if layer_sv.is_file():
                sv_inputs.append(layer_sv)
    return sv_inputs, extra_headers


def count_declared_properties(sv_files: list[Path]) -> tuple[set[str], set[str]]:
    asserts: set[str] = set()
    covers: set[str] = set()
    pat = re.compile(r"^\s*([A-Za-z_][A-Za-z0-9_$]*):\s*\n?\s*(assert|cover)\s+property", re.MULTILINE)
    for p in sv_files:
        if not p.is_file():
            continue
        for label, kind in pat.findall(p.read_text(encoding="utf-8")):
            if kind == "assert":
                asserts.add(label)
            else:
                covers.add(label)
    return asserts, covers


def run_sby_case(
    *,
    work_dir: Path,
    tag: str,
    top: str,
    mode: str,
    depth: int,
    engine: str,
    slang_inputs: list[Path],
    extra_files: list[Path],
    expect_pass: bool,
    remove_covers: bool = False,
    remove_asserts: bool = False,
) -> dict:
    t0 = monotonic()
    task_dir = work_dir / tag
    if task_dir.exists():
        shutil.rmtree(task_dir)
    task_dir.mkdir(parents=True, exist_ok=True)

    all_files = list(dict.fromkeys([*slang_inputs, *extra_files]))
    script_lines = [
        "plugin -i slang",
        f"read_slang --top {top} -I . " + " ".join(p.name for p in slang_inputs),
        f"prep -top {top}",
    ]
    if remove_covers:
        script_lines.append("chformal -cover -remove")
    if remove_asserts:
        script_lines.append("chformal -assert -remove")

    sby_text = (
        f"[options]\nmode {mode}\ndepth {depth}\nvcd off\n\n"
        f"[engines]\n{engine}\n\n"
        f"[script]\n" + "\n".join(script_lines) + "\n\n"
        f"[files]\n" + "\n".join(str(p.resolve()) for p in all_files) + "\n"
    )
    sby_path = task_dir / f"{tag}.sby"
    sby_path.write_text(sby_text, encoding="utf-8")

    sby_bin = os.environ.get("SBY", "sby")
    proc = subprocess.run(
        [sby_bin, "-f", "-d", str(task_dir / "run"), str(sby_path)],
        cwd=task_dir,
        capture_output=True,
        text=True,
    )
    elapsed = round(monotonic() - t0, 2)
    run_dir = task_dir / "run"
    status_file = run_dir / "status"
    status_word = status_file.read_text().split()[0] if status_file.is_file() else "ERROR"
    full_out = proc.stdout + "\n" + proc.stderr

    reached_covers = sorted(
        set(re.findall(r"Reached cover statement in step \d+ at [^:]+:\s*(\S+)", full_out))
    )

    if expect_pass:
        if proc.returncode != 0 or status_word != "PASS":
            raise AssertionError(
                f"SBY {tag} ({mode} d={depth}) failed (rc={proc.returncode}, status={status_word}):\n"
                f"{full_out[-2500:]}"
            )
    else:
        traces = sorted((run_dir / "engine_0").glob("trace*.yw")) if (run_dir / "engine_0").is_dir() else []
        if proc.returncode != 2 or status_word != "FAIL" or not traces:
            raise AssertionError(
                f"Negative mutation {tag} did not produce a counterexample "
                f"(rc={proc.returncode}, status={status_word}, traces={len(traces)}):\n"
                f"{full_out[-2000:]}"
            )

    return {
        "tag": tag,
        "mode": mode,
        "depth": depth,
        "status": "PASS" if expect_pass else "CAUGHT",
        "solver_status": status_word,
        "seconds": elapsed,
        "reached_covers": reached_covers,
    }


def run_ip_suite(spec: dict, rtl_dir: Path, work_dir: Path, engine: str) -> dict:
    name = spec["name"]
    top = spec["top"]
    formal_dir = rtl_dir / "formal"
    ip_work = work_dir / name
    ip_work.mkdir(parents=True, exist_ok=True)

    reset_sv = ip_work / f"{top}_sync_reset.sv"
    reset_sv.write_text(
        SYNC_RESET_SV
        + f"bind {top} ditdah_soc_formal_sync_reset u_ditdah_soc_formal_sync_reset "
        + "(.clock(clock_clock), .reset(reset_reset));\n",
        encoding="utf-8",
    )

    rtl_files = [rtl_dir / f"{top}.sv", *[rtl_dir / f for f in spec["rtl_extra"]]]
    for p in rtl_files:
        if not p.is_file():
            raise FileNotFoundError(f"Missing RTL source {p}")

    prove_formal, prove_hdrs = collect_unit_formal(formal_dir, top, ("Assume", "Safety"))
    cover_formal, cover_hdrs = collect_unit_formal(formal_dir, top, ("Assume", "Cover"))
    decl_asserts, _ = count_declared_properties(prove_formal)
    _, decl_covers = count_declared_properties(cover_formal)
    if not decl_asserts:
        raise RuntimeError(f"{name}: no declared safety assertions found")
    if not decl_covers:
        raise RuntimeError(f"{name}: no declared cover properties found")

    prove_res = run_sby_case(
        work_dir=ip_work,
        tag=f"{name}_prove",
        top=top,
        mode="prove",
        depth=spec["prove_depth"],
        engine=engine,
        slang_inputs=[*rtl_files, *prove_formal, reset_sv],
        extra_files=prove_hdrs,
        expect_pass=True,
        remove_covers=True,
    )

    cover_res = run_sby_case(
        work_dir=ip_work,
        tag=f"{name}_cover",
        top=top,
        mode="cover",
        depth=spec["cover_depth"],
        engine=engine,
        slang_inputs=[*rtl_files, *cover_formal, reset_sv],
        extra_files=cover_hdrs,
        expect_pass=True,
        remove_asserts=True,
    )
    reached_suffixes = {c.split(".")[-1] for c in cover_res["reached_covers"]}
    missing_covers = sorted(decl_covers - reached_suffixes)
    if missing_covers:
        raise AssertionError(f"{name}: unreached declared covers: {', '.join(missing_covers)}")

    mut_src = rtl_dir / spec["mut_file"]
    mutated_text = mutate_once(
        mut_src.read_text(encoding="utf-8"),
        spec["mut_pattern"],
        spec["mut_replacement"],
        f"{name}:{spec['mut_desc']}",
    )
    mut_dir = ip_work / "mutated_src"
    mut_dir.mkdir(parents=True, exist_ok=True)
    mut_dst = mut_dir / spec["mut_file"]
    mut_dst.write_text(mutated_text, encoding="utf-8")
    mut_rtl = [mut_dst if p.name == spec["mut_file"] else p for p in rtl_files]

    mut_res = run_sby_case(
        work_dir=ip_work,
        tag=f"{name}_neg_{spec['mut_desc']}",
        top=top,
        mode="bmc",
        depth=spec["mut_depth"],
        engine=engine,
        slang_inputs=[*mut_rtl, *prove_formal, reset_sv],
        extra_files=prove_hdrs,
        expect_pass=False,
        remove_covers=True,
    )

    return {
        "name": name,
        "asserts": len(decl_asserts),
        "covers": len(decl_covers),
        "prove": prove_res,
        "cover": cover_res,
        "mutation": {**mut_res, "desc": spec["mut_desc"]},
    }


def run_hetero_isolation(rtl_dir: Path, work_dir: Path, engine: str) -> dict:
    name = "hetero_isolation"
    top = "hetero_isolation_formal"
    formal_dir = rtl_dir / "formal"
    harness = REPO_ROOT / "formal/hetero_isolation/hetero_isolation_formal.sv"
    ip_work = work_dir / name
    ip_work.mkdir(parents=True, exist_ok=True)

    rtl_files = [rtl_dir / "DitDahAxiLiteXbar32.sv", rtl_dir / "DitDahA1SocAxiRouter.sv"]
    f_xbar, h_xbar = collect_unit_formal(formal_dir, "DitDahAxiLiteXbar32", ("Assume", "Safety"))
    f_a1, h_a1 = collect_unit_formal(formal_dir, "DitDahA1SocAxiRouter", ("Assume", "Safety"))
    slang_inputs = [*rtl_files, *f_xbar, *f_a1, harness]
    extra_hdrs = [*h_xbar, *h_a1]

    prove_res = run_sby_case(
        work_dir=ip_work,
        tag="hetero_isolation_prove",
        top=top,
        mode="prove",
        depth=12,
        engine=engine,
        slang_inputs=slang_inputs,
        extra_files=extra_hdrs,
        expect_pass=True,
        remove_covers=True,
    )

    cover_res = run_sby_case(
        work_dir=ip_work,
        tag="hetero_isolation_cover",
        top=top,
        mode="cover",
        depth=12,
        engine=engine,
        slang_inputs=slang_inputs,
        extra_files=extra_hdrs,
        expect_pass=True,
        remove_asserts=True,
    )
    if len(cover_res["reached_covers"]) < 2:
        raise AssertionError(f"hetero_isolation: expected >= 2 reached covers, got {cover_res['reached_covers']}")

    mut_src = rtl_dir / "DitDahAxiLiteXbar32.sv"
    mutated_text = mutate_once(
        mut_src.read_text(encoding="utf-8"),
        r"wire\s+\[1:0\]\s+cpu_r_bits_resp_0\s*=\s*[^;]+;",
        "wire [1:0] cpu_r_bits_resp_0 = 2'h0;",
        "hetero_isolation:drop_mcu_unmapped_decerr",
    )
    mut_dir = ip_work / "mutated_src"
    mut_dir.mkdir(parents=True, exist_ok=True)
    mut_dst = mut_dir / "DitDahAxiLiteXbar32.sv"
    mut_dst.write_text(mutated_text, encoding="utf-8")
    mut_inputs = [mut_dst, rtl_dir / "DitDahA1SocAxiRouter.sv", *f_xbar, *f_a1, harness]

    mut_res = run_sby_case(
        work_dir=ip_work,
        tag="hetero_isolation_neg_decerr",
        top=top,
        mode="bmc",
        depth=8,
        engine=engine,
        slang_inputs=mut_inputs,
        extra_files=extra_hdrs,
        expect_pass=False,
        remove_covers=True,
    )

    return {
        "name": name,
        "asserts": 2,
        "covers": len(cover_res["reached_covers"]),
        "prove": prove_res,
        "cover": cover_res,
        "mutation": {**mut_res, "desc": "drop_mcu_unmapped_decerr"},
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="Run SBY prove, cover, and RTL negative mutations for all 9 SoC IPs + hetero_isolation.")
    parser.add_argument("--rtl-dir", type=Path, default=REPO_ROOT / "build/formal_ips/rtl")
    parser.add_argument("--work-dir", type=Path, default=REPO_ROOT / "build/formal")
    parser.add_argument("--engine", type=str, default=default_engine())
    parser.add_argument("--jobs", type=int, default=formal_jobs())
    args = parser.parse_args()

    t0 = monotonic()
    rtl_dir = args.rtl_dir.resolve()
    work_dir = args.work_dir.resolve()
    work_dir.mkdir(parents=True, exist_ok=True)

    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        futs = [pool.submit(run_ip_suite, spec, rtl_dir, work_dir, args.engine) for spec in IP_SPECS]
        futs.append(pool.submit(run_hetero_isolation, rtl_dir, work_dir, args.engine))
        results = [f.result() for f in futs]

    total_s = round(monotonic() - t0, 2)
    report = {
        "engine": args.engine,
        "totalSeconds": total_s,
        "suites": results,
    }
    report_path = work_dir / "formal_report.json"
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    print(f"\nDitDah-SoC SBY Formal Suite ({args.engine}, {total_s}s)")
    print(f"{'Suite':<28} {'Asserts':>7} {'Prove':>10} {'Covers':>10} {'NegMut':>12} {'Time':>7}")
    print("-" * 78)
    for r in results:
        t_ip = round(r["prove"]["seconds"] + r["cover"]["seconds"] + r["mutation"]["seconds"], 2)
        p_str = f"{r['prove']['status']}(d{r['prove']['depth']})"
        c_str = f"{len(r['cover']['reached_covers'])}/{r['covers']}(d{r['cover']['depth']})"
        m_str = f"{r['mutation']['status']}(d{r['mutation']['depth']})"
        print(f"{r['name']:<28} {r['asserts']:>7} {p_str:>10} {c_str:>10} {m_str:>12} {t_ip:>6.2f}s")
    print(f"\nPASS all {len(results)} formal suites -> {report_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
