#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Parameterized Devicetree and AXI BootROM generator for DitDah-A1 SoCs."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import shutil
import struct
import subprocess
from string import Template

DTB_OFFSET = 0x40
RAM_BASE = 0x80000000
RAM_LIMIT = 1 << 48
WIDTHS = (64, 128, 256, 512)
FDT_MAGIC = 0xD00DFEED

RVA23S64_BASE = """
i m a f d c b h zicsr zicntr zihpm ziccif ziccrse ziccamoa zicclsm
za64rs zihintpause zic64b zicbom zicbop zicboz zfhmin zkt zihintntl
zicond zimop zcmop zcb zfa zawrs supm zifencei ss1p13 svbare sv39
svade ssccptr sstvecd sstvala sscounterenw svpbmt svinval svnapot sstc
sscofpmf ssnpm ssu64xl sha ssstateen shcounterenw shvstvala shtvala
shvstvecd shvsatpa shgatpa zba zbb zbs
""".split()

RVA23S64_VEC = ["v", "zvfhmin", "zvbb", "zvkt"]

LEGACY_BASE = """
zba zbb zbs zicsr zifencei zicntr zihpm zicbom zicbop zicboz zicond
svade svinval svnapot svpbmt sscofpmf ssnpm sstc
""".split()


def trampoline(rom_base: int) -> bytes:
    # a0 = mhartid, a1 = rom_base + DTB_OFFSET, jump to 0x8000_0000
    delta = DTB_OFFSET - 4
    return struct.pack(
        "<8I",
        0xF1402573,
        0x00000597,
        ((delta & 0xFFF) << 20) | 0x58593,
        0x00100293,
        0x01F29293,
        0x00028067,
        0x00000013,
        0x00000013,
    )


def cells64(value: int) -> str:
    return f"0x{value >> 32:x} 0x{value & 0xffffffff:08x}"


def cpu_map_node(harts: int, cluster_size: int) -> str:
    if cluster_size <= 0:
        return ""
    clusters = []
    for idx, start in enumerate(range(0, harts, cluster_size)):
        cores = "\n".join(
            f"                core{off} {{ cpu = <&cpu{start + off}>; }};"
            for off in range(min(cluster_size, harts - start))
        )
        clusters.append(f"            cluster{idx} {{\n{cores}\n            }};")
    return "        cpu-map {\n" + "\n".join(clusters) + "\n        };"


def cpu_nodes(harts: int, vlen: int, scalar: bool, sv48: bool, cluster_size: int) -> str:
    exts = list(RVA23S64_BASE)
    if sv48:
        exts.append("sv48")
    if not scalar:
        exts += RVA23S64_VEC + [f"zvl{vlen}b"]
    ext_lines = [
        ", ".join(f'"{e}"' for e in exts[i : i + 7]) for i in range(0, len(exts), 7)
    ]
    ext_prop = ",\n                ".join(ext_lines)
    legacy_exts = list(LEGACY_BASE) + ([] if scalar else ["zvbb", "zvfhmin", f"zvl{vlen}b"])
    legacy_prefix = "rv64imafdcbh_" if scalar else "rv64imafdcbvh_"
    legacy_isa = legacy_prefix + "_".join(sorted(set(legacy_exts)))
    mmu = "riscv,sv48" if sv48 else "riscv,sv39"

    nodes = [
        f"""        cpu{h}: cpu@{h:x} {{
            device_type = "cpu";
            compatible = "riscv";
            reg = <{h}>;
            status = "okay";
            mmu-type = "{mmu}";
            riscv,isa = "{legacy_isa}";
            riscv,isa-base = "rv64i";
            riscv,isa-extensions =
                {ext_prop};
            riscv,cbom-block-size = <64>;
            riscv,cboz-block-size = <64>;
            riscv,cbop-block-size = <64>;

            cpu{h}_intc: interrupt-controller {{
                compatible = "riscv,cpu-intc";
                interrupt-controller;
                #address-cells = <0>;
                #interrupt-cells = <1>;
            }};
        }};"""
        for h in range(harts)
    ]
    cmap = cpu_map_node(harts, cluster_size)
    if cmap:
        nodes.append(cmap)
    return "\n\n".join(nodes)


def interrupt_map(harts: int, first: int, second: int) -> str:
    return ",\n                ".join(
        f"<&cpu{h}_intc {first} &cpu{h}_intc {second}>" for h in range(harts)
    )


def write_hex(path: Path, dtb: bytes, rom_base: int, rom_bytes: int, data_width: int) -> None:
    if len(dtb) < 40 or struct.unpack_from(">2I", dtb) != (FDT_MAGIC, len(dtb)):
        raise ValueError("invalid FDT header or total size")
    if len(dtb) > rom_bytes - DTB_OFFSET:
        raise ValueError(f"DTB ({len(dtb)} B) exceeds {rom_bytes - DTB_OFFSET}-byte ROM payload")
    rom = bytearray(rom_bytes)
    rom[:32] = trampoline(rom_base)
    rom[DTB_OFFSET : DTB_OFFSET + len(dtb)] = dtb
    lanes = data_width // 8
    with path.open("w", encoding="ascii") as f:
        for off in range(0, len(rom), lanes):
            f.write(rom[off : off + lanes][::-1].hex() + "\n")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--harts", type=int, default=4)
    parser.add_argument("--cluster-size", type=int, default=0)
    parser.add_argument("--vlen", type=int, default=256)
    parser.add_argument("--scalar", action="store_true")
    parser.add_argument("--sv48", action="store_true")
    parser.add_argument("--rom-base", type=lambda x: int(x, 0), default=0x00010000)
    parser.add_argument("--rom-kb", type=int, default=64)
    parser.add_argument("--ram-mb", type=int, default=40)
    parser.add_argument("--clk-hz", type=int, default=40_000_000)
    parser.add_argument("--timebase-hz", type=int, default=1_000_000)
    parser.add_argument("--data-width", type=int, choices=WIDTHS, default=64)
    parser.add_argument("--bootargs", default="console=ttyS0,115200 earlycon=sbi")
    parser.add_argument("--template", type=Path)
    parser.add_argument("--output-dir", type=Path, default=Path("build/bootrom"))
    parser.add_argument("--dts-only", action="store_true")
    args = parser.parse_args()

    if not 1 <= args.harts <= 16:
        parser.error("--harts must be between 1 and 16")
    ram_size = args.ram_mb << 20
    if not 0 < ram_size <= RAM_LIMIT - RAM_BASE:
        parser.error("--ram-mb out of range")

    tpl_default = Path(__file__).resolve().parent / "templates" / (
        "ditdah_a1_16h.dts.tmpl" if args.harts > 4 else "ditdah_a1_4h.dts.tmpl"
    )
    tpl_path = args.template or tpl_default
    dts_text = Template(tpl_path.read_text(encoding="ascii")).substitute(
        bootargs=json.dumps(args.bootargs),
        initrd="",
        timebase_hz=args.timebase_hz,
        cpus=cpu_nodes(args.harts, args.vlen, args.scalar, args.sv48, args.cluster_size),
        ram_size=cells64(ram_size),
        clint_interrupts=interrupt_map(args.harts, 3, 7),
        plic_interrupts=interrupt_map(args.harts, 11, 9),
        clk_hz=args.clk_hz,
    )

    args.output_dir.mkdir(parents=True, exist_ok=True)
    dts_path = args.output_dir / "ditdah_a1.dts"
    dts_path.write_text(dts_text, encoding="ascii")
    if args.dts_only:
        print(f"Wrote {dts_path}")
        return 0

    dtc = shutil.which("dtc")
    if not dtc:
        raise RuntimeError("dtc not found in PATH")
    dtb_path = args.output_dir / "ditdah_a1.dtb"
    subprocess.run([dtc, "-I", "dts", "-O", "dtb", "-o", str(dtb_path), str(dts_path)], check=True)
    hex_path = args.output_dir / "bootrom.hex"
    write_hex(hex_path, dtb_path.read_bytes(), args.rom_base, args.rom_kb * 1024, args.data_width)
    print(f"Generated {dts_path}, {dtb_path}, {hex_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
