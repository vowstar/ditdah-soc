#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Inventory CIRCT StorageArray and DitDahE2Sram memories, emit ASIC wrappers, and generate DFT manifests."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
import math
import os
from pathlib import Path
import re

MEM_RE = re.compile(r"reg\s+(?:\[(?P<msb>[0-9]+):0\]\s+)?Memory\s*\[0:(?P<last>[0-9]+)\]\s*;")
# REUSE-IgnoreStart
GENERATED_SV_HEADER = (
    "// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>",
    "// SPDX-License-Identifier: MIT",
)
# REUSE-IgnoreEnd
E2_MEM_RE = re.compile(r"reg\s+\[WIDTH-1:0\]\s+memory\s*\[0:DEPTH-1\]\s*;")
MOD_RE = re.compile(r"(?m)^\s*module\s+([\w$]+)")
MOD_HEADER_RE = re.compile(
    r"(?ms)^\s*module\s+(?P<name>[\w$]+)\s*(?:#\s*\((?P<params>.*?)\)\s*)?\((?P<ports>.*?)\)\s*;"
)
PORT_ENTRY_RE = re.compile(
    r"^(?:(?P<dir>input|output|inout)\s+)?(?:(?:wire|reg|logic)\s+)?"
    r"(?:(?P<range>\[[^\]]+\])\s+)?(?P<name>[\w$]+)$"
)
PARAM_INT_RE = re.compile(r"parameter\s+(?:int\s+)?(?P<name>\w+)\s*=\s*(?P<val>[0-9]+)")


@dataclass(frozen=True)
class PortSpec:
    direction: str
    width_expr: str
    width_bits: int | None
    name: str


@dataclass(frozen=True)
class MemorySpec:
    file: str
    module: str
    kind: str
    depth: int
    width: int
    addr_bits: int
    mask_granularity: int
    port_type: str
    ports: tuple[PortSpec, ...]
    parameterized: bool = False
    read_latency: int = 1


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
    text = re.sub(r"//[^\n]*", "", text)
    return text


def eval_range_bits(range_str: str) -> int | None:
    if not range_str:
        return 1
    m = re.match(r"^\[\s*([0-9]+)\s*:\s*([0-9]+)\s*\]$", range_str.strip())
    if not m:
        return None
    hi, lo = int(m.group(1)), int(m.group(2))
    return abs(hi - lo) + 1


def parse_module_ports(sv_text: str) -> tuple[str | None, dict[str, int], list[PortSpec]]:
    clean = strip_comments(sv_text)
    hdr = MOD_HEADER_RE.search(clean)
    if not hdr:
        m = MOD_RE.search(clean)
        return (m.group(1) if m else None, {}, [])

    mod_name = hdr.group("name")
    params: dict[str, int] = {}
    if hdr.group("params"):
        for pm in PARAM_INT_RE.finditer(hdr.group("params")):
            params[pm.group("name")] = int(pm.group("val"))

    ports: list[PortSpec] = []
    cur_dir = "input"
    cur_range = ""
    for raw_item in hdr.group("ports").split(","):
        item = " ".join(raw_item.split())
        if not item:
            continue
        pm = PORT_ENTRY_RE.match(item)
        if not pm:
            continue
        if pm.group("dir"):
            cur_dir = pm.group("dir")
            cur_range = pm.group("range") or ""
        elif pm.group("range"):
            cur_range = pm.group("range")
        ports.append(
            PortSpec(
                direction=cur_dir,
                width_expr=cur_range,
                width_bits=eval_range_bits(cur_range),
                name=pm.group("name"),
            )
        )
    return mod_name, params, ports


def collect_sv_entries(src_dir: Path) -> list[str]:
    fl = src_dir / "filelist.f"
    if fl.is_file():
        entries: list[str] = []
        for raw in fl.read_text(encoding="utf-8").splitlines():
            entry = raw.strip()
            if entry and entry.endswith(".sv"):
                entries.append(entry)
        return entries
    return [p.name for p in sorted(src_dir.glob("*.sv"))]


def detect_memory(entry: str, sv_text: str) -> MemorySpec | None:
    mod_name, params, ports = parse_module_ports(sv_text)
    fallback_mod = mod_name or Path(entry).stem
    port_by_name = {p.name: p for p in ports}

    m = MEM_RE.search(sv_text)
    if m:
        width = int(m.group("msb")) + 1 if m.group("msb") else 1
        depth = int(m.group("last")) + 1
        addr_bits = max(1, math.ceil(math.log2(depth))) if depth > 1 else 1
        if "R0_clk" in sv_text and "W0_clk" in sv_text:
            kind = "sdp"
            port_type = "1R1W"
        else:
            kind = "sp"
            port_type = "1RW"

        mask_port = port_by_name.get("W0_mask") or port_by_name.get("RW0_wmask")
        if mask_port and mask_port.width_bits is not None:
            if mask_port.width_bits == 1:
                mask_gran = width
            elif mask_port.width_bits > 1:
                if width % mask_port.width_bits != 0:
                    raise ValueError(
                        f"{fallback_mod}: mask width {mask_port.width_bits} does not divide data width {width}"
                    )
                mask_gran = width // mask_port.width_bits
            else:
                mask_gran = width
        else:
            mask_gran = width

        return MemorySpec(
            file=entry,
            module=fallback_mod,
            kind=kind,
            depth=depth,
            width=width,
            addr_bits=addr_bits,
            mask_granularity=mask_gran,
            port_type=port_type,
            ports=tuple(ports),
            parameterized=False,
        )

    if fallback_mod == "DitDahE2Sram" and E2_MEM_RE.search(sv_text):
        depth = params.get("DEPTH", 1024)
        width = params.get("WIDTH", 32)
        mask_gran = params.get("MASK_GRANULARITY", 8)
        read_lat = params.get("READ_LATENCY", 1)
        addr_bits = max(1, math.ceil(math.log2(depth))) if depth > 1 else 1
        return MemorySpec(
            file=entry,
            module=fallback_mod,
            kind="sp_masked",
            depth=depth,
            width=width,
            addr_bits=addr_bits,
            mask_granularity=mask_gran,
            port_type="1RW",
            ports=tuple(ports),
            parameterized=True,
            read_latency=read_lat,
        )

    return None


def load_macro_map(path: Path | None) -> dict:
    if path is None:
        return {}
    return json.loads(path.read_text(encoding="utf-8"))


def resolve_macro_entry(mem: MemorySpec, macro_map: dict) -> tuple[dict, bool]:
    by_mod = macro_map.get("by_module", {})
    by_shape = macro_map.get("by_shape", {})
    shape_key = f"{mem.kind}:{mem.depth}x{mem.width}"
    if mem.module in by_mod:
        return by_mod[mem.module], True
    if shape_key in by_shape:
        return by_shape[shape_key], True
    default_name = f"DITDAH_SRAM_{mem.kind.upper()}_{mem.depth}X{mem.width}"
    return {
        "macro_name": default_name,
        "dft_library": f"${{SRAM_LIB_DIR}}/{default_name}.lvlib",
        "timing_library": f"${{SRAM_LIB_DIR}}/{default_name}.lib",
        "verilog_model": f"${{SRAM_LIB_DIR}}/{default_name}.v",
        "port_map": {},
        "active_low_pins": [],
        "strap_ties": {},
    }, False


def render_macro_instance(mem: MemorySpec, entry: dict) -> list[str]:
    macro_name = entry.get("macro_name", f"DITDAH_SRAM_{mem.kind.upper()}_{mem.depth}X{mem.width}")
    port_map: dict[str, str] = entry.get("port_map", {})
    active_low: set[str] = set(entry.get("active_low_pins", []))
    strap_ties: dict[str, str] = entry.get("strap_ties", {})

    lines: list[str] = []
    if strap_ties:
        lines.append("    // Target macro margin/power straps isolated inside wrapper boundary.")
    conns: list[tuple[str, str]] = []
    for p in mem.ports:
        dst_pin = port_map.get(p.name, p.name)
        expr = f"~{p.name}" if (dst_pin in active_low and p.direction == "input") else p.name
        conns.append((dst_pin, expr))
    for pin_name, tie_expr in strap_ties.items():
        conns.append((pin_name, tie_expr))

    lines.append(f"    {macro_name} u_sram_macro (")
    for idx, (pin, expr) in enumerate(conns):
        comma = "," if idx + 1 < len(conns) else ""
        lines.append(f"        .{pin:<16}({expr}){comma}")
    lines.append("    );")
    return lines


def render_e2_macro_instance(mem: MemorySpec, entry: dict) -> list[str]:
    macro_name = entry.get("macro_name", f"DITDAH_SRAM_{mem.kind.upper()}_{mem.depth}X{mem.width}")
    port_map: dict[str, str] = entry.get("port_map", {})
    strap_ties: dict[str, str] = entry.get("strap_ties", {})

    default_pins = [
        ("clock", "CLK", "clock"),
        ("ceb", "CEB", "macro_ceb"),
        ("web", "WEB", "macro_web"),
        ("bweb", "BWEB", "macro_bweb"),
        ("address", "A", "address"),
        ("writeData", "D", "writeData"),
        ("readData", "Q", "macro_rdata"),
    ]
    conns: list[tuple[str, str]] = []
    for logical, default_pin, expr in default_pins:
        dst_pin = port_map.get(logical, default_pin)
        conns.append((dst_pin, expr))
    for pin_name, tie_expr in strap_ties.items():
        conns.append((pin_name, tie_expr))

    lines: list[str] = []
    if strap_ties:
        lines.append("    // Target macro margin/power straps isolated inside wrapper boundary.")
    lines.append(f"    {macro_name} u_sram_macro (")
    for idx, (pin, expr) in enumerate(conns):
        comma = "," if idx + 1 < len(conns) else ""
        lines.append(f"        .{pin:<16}({expr}){comma}")
    lines.append("    );")
    return lines


def render_storage_array_wrapper(mem: MemorySpec, entry: dict) -> str:
    port_lines: list[str] = []
    for idx, p in enumerate(mem.ports):
        comma = "," if idx + 1 < len(mem.ports) else ""
        rng = f" {p.width_expr}" if p.width_expr else ""
        port_lines.append(f"    {p.direction:<6} logic{rng} {p.name}{comma}")

    port_names = {p.name: p for p in mem.ports}
    w_range = f"[{mem.width - 1}:0] " if mem.width > 1 else ""

    behav: list[str] = [f"    reg {w_range}mem_array [0:{mem.depth - 1}];"]
    if mem.kind == "sdp":
        behav.extend([
            f"    logic {w_range}r0_data_q;",
            "    always_ff @(posedge R0_clk) begin",
            "        if (R0_en) r0_data_q <= mem_array[R0_addr];",
            "    end",
            "    assign R0_data = r0_data_q;",
        ])
        wmask = port_names.get("W0_mask")
        if wmask and wmask.width_bits == 1:
            behav.extend([
                "    always_ff @(posedge W0_clk) begin",
                "        if (W0_en && W0_mask) mem_array[W0_addr] <= W0_data;",
                "    end",
            ])
        elif wmask and wmask.width_bits and wmask.width_bits > 1:
            lanes = wmask.width_bits
            if mem.width % lanes != 0:
                raise ValueError(f"{mem.module}: W0_mask width {lanes} does not divide data width {mem.width}")
            gran = mem.mask_granularity
            behav.extend([
                "    always_ff @(posedge W0_clk) begin",
                "        if (W0_en) begin",
                f"            for (int lane = 0; lane < {lanes}; lane = lane + 1) begin",
                f"                if (W0_mask[lane]) mem_array[W0_addr][lane*{gran} +: {gran}] <= W0_data[lane*{gran} +: {gran}];",
                "            end",
                "        end",
                "    end",
            ])
        else:
            behav.extend([
                "    always_ff @(posedge W0_clk) begin",
                "        if (W0_en) mem_array[W0_addr] <= W0_data;",
                "    end",
            ])
    else:
        has_wmode = "RW0_wmode" in port_names
        behav.append(f"    logic {w_range}rw0_rdata_q;")
        behav.append("    always_ff @(posedge RW0_clk) begin")
        if has_wmode:
            behav.append("        if (RW0_en && RW0_wmode) begin")
        else:
            behav.append("        if (RW0_en) begin")
        rwmask = port_names.get("RW0_wmask")
        if rwmask and rwmask.width_bits == 1:
            behav.append("            if (RW0_wmask) mem_array[RW0_addr] <= RW0_wdata;")
        elif rwmask and rwmask.width_bits and rwmask.width_bits > 1:
            lanes = rwmask.width_bits
            if mem.width % lanes != 0:
                raise ValueError(f"{mem.module}: RW0_wmask width {lanes} does not divide data width {mem.width}")
            gran = mem.mask_granularity
            behav.extend([
                f"            for (int lane = 0; lane < {lanes}; lane = lane + 1) begin",
                f"                if (RW0_wmask[lane]) mem_array[RW0_addr][lane*{gran} +: {gran}] <= RW0_wdata[lane*{gran} +: {gran}];",
                "            end",
            ])
        elif "RW0_wdata" in port_names:
            behav.append("            mem_array[RW0_addr] <= RW0_wdata;")
        if has_wmode:
            behav.extend([
                "        end else if (RW0_en) begin",
                "            rw0_rdata_q <= mem_array[RW0_addr];",
                "        end",
            ])
        else:
            behav.extend([
                "        end",
                "        if (RW0_en) rw0_rdata_q <= mem_array[RW0_addr];",
            ])
        behav.append("    end")
        if "RW0_rdata" in port_names:
            behav.append("    assign RW0_rdata = rw0_rdata_q;")

    macro_lines = render_macro_instance(mem, entry)
    lines = [
        *GENERATED_SV_HEADER,
        f"// Generated ASIC structural SRAM wrapper for {mem.module} ({mem.port_type}, {mem.depth}x{mem.width}).",
        "",
        f"module {mem.module} (",
        *port_lines,
        ");",
        "`ifdef SYNTHESIS",
        *macro_lines,
        "`else",
        *behav,
        "`endif",
        "endmodule",
        "",
    ]
    return "\n".join(lines)


def render_e2_sram_wrapper(mem: MemorySpec, entry: dict) -> str:
    macro_lines = render_e2_macro_instance(mem, entry)
    lines = [
        *GENERATED_SV_HEADER,
        f"// Generated ASIC structural SRAM wrapper for {mem.module} ({mem.port_type}, default {mem.depth}x{mem.width}).",
        "",
        "module DitDahE2Sram #(",
        f"    parameter int DEPTH = {mem.depth},",
        f"    parameter int WIDTH = {mem.width},",
        f"    parameter int MASK_GRANULARITY = {mem.mask_granularity},",
        f"    parameter int READ_LATENCY = {mem.read_latency},",
        "    parameter int ADDRESS_WIDTH = DEPTH > 1 ? $clog2(DEPTH) : 1",
        ") (",
        "    input  logic                              clock,",
        "    input  logic [ADDRESS_WIDTH-1:0]          address,",
        "    input  logic                              readEnable,",
        "    input  logic [WIDTH/MASK_GRANULARITY-1:0] writeMask,",
        "    input  logic [WIDTH-1:0]                  writeData,",
        "    output logic [WIDTH-1:0]                  readData",
        ");",
        "`ifdef SYNTHESIS",
        "    generate",
        f"        if (DEPTH != {mem.depth} || WIDTH != {mem.width} ||",
        f"            MASK_GRANULARITY != {mem.mask_granularity} ||",
        "            (READ_LATENCY != 1 && READ_LATENCY != 2)) begin : gen_param_mismatch",
        f'            $error("DitDahE2Sram ASIC wrapper expects DEPTH={mem.depth} WIDTH={mem.width} MASK_GRANULARITY={mem.mask_granularity} READ_LATENCY in {{1,2}}");',
        "        end",
        "    endgenerate",
        "",
        "    logic             syn_valid_addr;",
        "    logic             macro_ceb;",
        "    logic             macro_web;",
        "    logic [WIDTH-1:0] macro_bweb;",
        "    logic [WIDTH-1:0] macro_rdata;",
        "",
        "    assign syn_valid_addr = {1'b0, address} < (ADDRESS_WIDTH + 1)'(DEPTH);",
        "    assign macro_ceb      = ~((readEnable || (|writeMask)) && syn_valid_addr);",
        "    assign macro_web      = ~((|writeMask) && syn_valid_addr);",
        "    always_comb begin",
        "        for (int lane = 0; lane < WIDTH / MASK_GRANULARITY; lane = lane + 1) begin",
        "            macro_bweb[lane*MASK_GRANULARITY +: MASK_GRANULARITY] = {MASK_GRANULARITY{~writeMask[lane]}};",
        "        end",
        "    end",
        "",
        *macro_lines,
        "",
        "    generate",
        "        if (READ_LATENCY == 1) begin : gen_syn_read_one",
        "            assign readData = macro_rdata;",
        "        end else begin : gen_syn_read_two",
        "            logic             syn_pending_q;",
        "            logic [WIDTH-1:0] syn_rdata_q;",
        "            always_ff @(posedge clock) begin",
        "                syn_pending_q <= readEnable && syn_valid_addr;",
        "                if (syn_pending_q) syn_rdata_q <= macro_rdata;",
        "            end",
        "            assign readData = syn_rdata_q;",
        "        end",
        "    endgenerate",
        "`else",
        "    reg [WIDTH-1:0] mem_array [0:DEPTH-1];",
        "    logic valid_addr;",
        "    assign valid_addr = {1'b0, address} < (ADDRESS_WIDTH + 1)'(DEPTH);",
        "    generate",
        "        if (READ_LATENCY == 1) begin : gen_read_one",
        "            always_ff @(posedge clock) begin",
        "                if (readEnable && valid_addr) readData <= mem_array[address];",
        "            end",
        "        end else begin : gen_read_two",
        "            logic             pending_q;",
        "            logic [WIDTH-1:0] sampled_q;",
        "            always_ff @(posedge clock) begin",
        "                pending_q <= readEnable && valid_addr;",
        "                if (readEnable && valid_addr) sampled_q <= mem_array[address];",
        "                if (pending_q) readData <= sampled_q;",
        "            end",
        "        end",
        "    endgenerate",
        "    always_ff @(posedge clock) begin",
        "        for (int lane = 0; lane < WIDTH / MASK_GRANULARITY; lane = lane + 1) begin",
        "            if (valid_addr && writeMask[lane]) begin",
        "                mem_array[address][lane*MASK_GRANULARITY +: MASK_GRANULARITY] <=",
        "                    writeData[lane*MASK_GRANULARITY +: MASK_GRANULARITY];",
        "            end",
        "        end",
        "    end",
        "`endif",
        "endmodule",
        "",
    ]
    return "\n".join(lines)


def emit_wrappers(memories: list[MemorySpec], out_dir: Path, macro_map: dict) -> list[str]:
    out_dir.mkdir(parents=True, exist_ok=True)
    emitted: list[str] = []
    for mem in memories:
        entry, _ = resolve_macro_entry(mem, macro_map)
        wrapper_name = f"{mem.module}_asic_wrapper.sv"
        if mem.parameterized and mem.module == "DitDahE2Sram":
            sv_text = render_e2_sram_wrapper(mem, entry)
        else:
            sv_text = render_storage_array_wrapper(mem, entry)
        (out_dir / wrapper_name).write_text(sv_text, encoding="utf-8")
        emitted.append(wrapper_name)
    fl_lines = [
        *GENERATED_SV_HEADER,
        *emitted,
        "",
    ]
    (out_dir / "wrapper_filelist.f").write_text("\n".join(fl_lines), encoding="utf-8")
    return emitted


def emit_dft_manifest(
    memories: list[MemorySpec],
    manifest_path: Path,
    filelist_path: Path,
    wrapper_dir: Path | None,
    macro_map: dict,
) -> None:
    sram_lib_dir = os.environ.get("SRAM_LIB_DIR", "")
    dft_entries: list[dict] = []
    fl_lines: list[str] = [
        *GENERATED_SV_HEADER,
        "// Memory-BIST and DFT filelist for ASIC SRAM wrappers (parameterized by ${SRAM_LIB_DIR}).",
    ]
    seen_models: set[str] = set()
    fl_parent = filelist_path.parent.resolve()

    for mem in memories:
        entry, mapped = resolve_macro_entry(mem, macro_map)
        macro_name = entry.get("macro_name", f"DITDAH_SRAM_{mem.kind.upper()}_{mem.depth}X{mem.width}")
        dft_lib = entry.get("dft_library", entry.get("lib_view", f"${{SRAM_LIB_DIR}}/{macro_name}.lvlib"))
        timing_lib = entry.get("timing_library", entry.get("timing_lib", f"${{SRAM_LIB_DIR}}/{macro_name}.lib"))
        verilog_model = entry.get("verilog_model", f"${{SRAM_LIB_DIR}}/{macro_name}.v")
        wrapper_name = f"{mem.module}_asic_wrapper.sv"
        if wrapper_dir is not None:
            wrapper_ref = Path(os.path.relpath((wrapper_dir / wrapper_name).resolve(), fl_parent)).as_posix()
        else:
            wrapper_ref = f"${{SRAM_WRAPPER_DIR}}/{wrapper_name}"

        dft_entries.append({
            "module": mem.module,
            "sourceFile": mem.file,
            "wrapperFile": wrapper_name,
            "macroName": macro_name,
            "macroMapped": mapped,
            "kind": mem.kind,
            "portType": mem.port_type,
            "depth": mem.depth,
            "width": mem.width,
            "addrBits": mem.addr_bits,
            "maskGranularity": mem.mask_granularity,
            "ports": [
                {
                    "name": p.name,
                    "direction": p.direction,
                    "width": p.width_bits if p.width_bits is not None else p.width_expr,
                }
                for p in mem.ports
            ],
            "strapTies": entry.get("strap_ties", {}),
            "views": {
                "dftLibrary": dft_lib,
                "timingLibrary": timing_lib,
                "verilogModel": verilog_model,
            },
        })

        if verilog_model not in seen_models:
            seen_models.add(verilog_model)
            fl_lines.append(verilog_model)
        fl_lines.append(wrapper_ref)

    manifest_path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "schemaVersion": 1,
        "sramLibDirVar": "${SRAM_LIB_DIR}",
        "sramLibConfigured": bool(sram_lib_dir),
        "memoryCount": len(dft_entries),
        "memories": dft_entries,
    }
    manifest_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    filelist_path.parent.mkdir(parents=True, exist_ok=True)
    filelist_path.write_text("\n".join(fl_lines) + "\n", encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True, help="Input RTL directory containing filelist.f or .sv files")
    parser.add_argument("--manifest", type=Path, default=None, help="Backward-compatible JSON inventory manifest output")
    parser.add_argument("--inventory", type=Path, default=None, help="JSON memory inventory output (same schema as --manifest)")
    parser.add_argument("--emit-wrappers", type=Path, default=None, help="Output directory for generated *_asic_wrapper.sv shells")
    parser.add_argument("--dft-manifest", type=Path, default=None, help="Output path for DFT memory JSON manifest")
    parser.add_argument("--dft-filelist", type=Path, default=None, help="Output path for companion sram_dft.f filelist")
    parser.add_argument("--macro-map", type=Path, default=None, help="Optional external JSON macro mapping file")
    args = parser.parse_args(argv)

    if not any([args.manifest, args.inventory, args.emit_wrappers, args.dft_manifest]):
        parser.error("Specify at least one of --manifest, --inventory, --emit-wrappers, or --dft-manifest")

    src_dir = args.input.resolve()
    pdk_dir = os.environ.get("TECH_PDK_DIR", "")
    lib_dir = os.environ.get("TECH_LIB_DIR", "")
    macro_map = load_macro_map(args.macro_map)

    memories: list[MemorySpec] = []
    for entry in collect_sv_entries(src_dir):
        sv_path = src_dir / entry
        if not sv_path.is_file():
            continue
        spec = detect_memory(entry, sv_path.read_text(encoding="utf-8"))
        if spec is not None:
            memories.append(spec)

    inventory_payload = {
        "techPdkConfigured": bool(pdk_dir),
        "techLibConfigured": bool(lib_dir),
        "memoryCount": len(memories),
        "memories": [
            {
                "file": m.file,
                "module": m.module,
                "kind": m.kind,
                "depth": m.depth,
                "width": m.width,
            }
            for m in memories
        ],
    }

    for inv_path in [p for p in (args.manifest, args.inventory) if p is not None]:
        inv_path.parent.mkdir(parents=True, exist_ok=True)
        inv_path.write_text(json.dumps(inventory_payload, indent=2) + "\n", encoding="utf-8")
        print(f"Inventoried {len(memories)} SRAM macros -> {inv_path}")

    if args.emit_wrappers is not None:
        emitted = emit_wrappers(memories, args.emit_wrappers, macro_map)
        print(f"Emitted {len(emitted)} ASIC SRAM wrappers -> {args.emit_wrappers}")

    if args.dft_manifest is not None:
        fl_path = args.dft_filelist or (args.dft_manifest.parent / "sram_dft.f")
        emit_dft_manifest(memories, args.dft_manifest, fl_path, args.emit_wrappers, macro_map)
        print(f"Generated DFT manifest -> {args.dft_manifest} (filelist -> {fl_path})")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
