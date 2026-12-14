#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Build and verify Zephyr RTOS and fallback smoke images for DitDah SoC CPUs."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys

SCRIPT_DIR = Path(__file__).resolve().parent
SOC_REPO_ROOT = SCRIPT_DIR.parent.parent

BOARD_SPECS = {
    "ditdah_a1": {
        "prefix_env": "RV64_PREFIX",
        "default_prefix": "riscv64-unknown-elf-",
        "expected_entry": 0x80000000,
        "elf_class": "ELF64",
        "max_ram_bytes": 2 * 1024 * 1024,
        "require_rve": False,
        "forbid_div": False,
        "forbid_atomic": False,
        "forbid_compressed": False,
    },
    "ditdah_e1": {
        "prefix_env": "RV32_PREFIX",
        "default_prefix": "riscv32-unknown-elf-",
        "expected_entry": 0x00000000,
        "elf_class": "ELF32",
        "max_ram_bytes": 128 * 1024,
        "require_rve": True,
        "forbid_div": True,
        "forbid_atomic": True,
        "forbid_compressed": True,
    },
    "ditdah_e2": {
        "prefix_env": "RV32_PREFIX",
        "default_prefix": "riscv32-unknown-elf-",
        "expected_entry": 0x00000000,
        "elf_class": "ELF32",
        "max_ram_bytes": 128 * 1024,
        "require_rve": False,
        "forbid_div": False,
        "forbid_atomic": False,
        "forbid_compressed": False,
    },
}

RVE_FORBIDDEN_REGS = re.compile(
    r"\b(?:s[2-9]|s1[01]|a[67]|t[3-6]|x1[6-9]|x2[0-9]|x3[01])\b"
)
DIV_MNEMONICS = {"div", "divu", "rem", "remu", "divw", "divuw", "remw", "remuw"}
ATOMIC_PREFIXES = ("lr.", "sc.", "amo")


def sha256_file(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def resolve_tool_prefix(prefix: str) -> str:
    gcc_path = shutil.which(prefix + "gcc")
    if not gcc_path:
        raise RuntimeError(f"Toolchain compiler '{prefix}gcc' not found in PATH")
    return gcc_path[: -len("gcc")]


def discover_zephyr_base(cli_value: Path | None) -> Path | None:
    candidates = []
    if cli_value is not None:
        candidates.append(cli_value)
    if os.environ.get("ZEPHYR_BASE"):
        candidates.append(Path(os.environ["ZEPHYR_BASE"]))
    for cand in candidates:
        resolved = cand.expanduser().resolve()
        if (resolved / "CMakeLists.txt").is_file() and (resolved / "VERSION").is_file():
            return resolved
    return None


def discover_python(cli_value: str | None) -> str:
    if cli_value:
        return cli_value
    env_py = os.environ.get("ZEPHYR_PYTHON")
    if env_py:
        return env_py
    return sys.executable


def bin_to_verilog_hex32(bin_path: Path, hex_path: Path) -> int:
    data = bin_path.read_bytes()
    pad = (-len(data)) % 4
    if pad:
        data += b"\x00" * pad
    words = [
        f"{struct.unpack_from('<I', data, off)[0]:08x}"
        for off in range(0, len(data), 4)
    ]
    hex_path.write_text("\n".join(words) + ("\n" if words else ""), encoding="ascii")
    return len(words)


def verify_elf(
    elf_path: Path,
    tool_prefix: str,
    spec: dict,
    allow_compressed: bool = False,
) -> dict:
    readelf_out = subprocess.check_output(
        [tool_prefix + "readelf", "-W", "-h", "-l", str(elf_path)],
        text=True,
    )
    class_m = re.search(r"Class:\s+(ELF\d+)", readelf_out)
    entry_m = re.search(r"Entry point address:\s+0x([0-9a-fA-F]+)", readelf_out)
    flags_m = re.search(r"Flags:\s+0x([0-9a-fA-F]+)(.*)", readelf_out)
    if not (class_m and entry_m and flags_m):
        raise RuntimeError(f"Failed to parse ELF header for {elf_path}")

    elf_class = class_m.group(1)
    entry_addr = int(entry_m.group(1), 16)
    flags_hex = int(flags_m.group(1), 16)
    flags_desc = flags_m.group(2).strip()

    if elf_class != spec["elf_class"]:
        raise RuntimeError(
            f"{elf_path}: expected {spec['elf_class']}, got {elf_class}"
        )
    if entry_addr != spec["expected_entry"]:
        raise RuntimeError(
            f"{elf_path}: expected entry 0x{spec['expected_entry']:x}, "
            f"got 0x{entry_addr:x}"
        )
    if spec["require_rve"] and "RVE" not in flags_desc:
        raise RuntimeError(f"{elf_path}: missing RVE flag in '{flags_desc}'")

    # Compute total RAM span from PT_LOAD segments
    min_addr = None
    max_end = 0
    for line in readelf_out.splitlines():
        fields = line.split()
        if fields and fields[0] == "LOAD":
            vaddr = int(fields[2], 16)
            memsz = int(fields[5], 16)
            if memsz == 0:
                continue
            min_addr = vaddr if min_addr is None else min(min_addr, vaddr)
            max_end = max(max_end, vaddr + memsz)
    ram_span = (max_end - min_addr) if min_addr is not None else 0
    if ram_span > spec["max_ram_bytes"]:
        raise RuntimeError(
            f"{elf_path}: RAM footprint {ram_span} B exceeds limit "
            f"{spec['max_ram_bytes']} B"
        )

    # Disassemble and verify ISA legality
    objdump_out = subprocess.check_output(
        [tool_prefix + "objdump", "-d", "-M", "no-aliases", str(elf_path)],
        text=True,
    )
    insn_count = 0
    compressed_count = 0
    forbid_compressed = spec["forbid_compressed"] and not allow_compressed
    insn_re = re.compile(r"^\s*[0-9a-f]+:\s+([0-9a-f]+)\s+([a-z0-9_.]+)(?:\s+(.*))?$")
    for line in objdump_out.splitlines():
        m = insn_re.match(line)
        if not m:
            continue
        encoding_hex, mnemonic, operands = m.group(1), m.group(2), m.group(3) or ""
        operands = operands.split("#", 1)[0].strip()
        insn_count += 1
        if len(encoding_hex) == 4:
            compressed_count += 1
            if forbid_compressed:
                raise RuntimeError(
                    f"{elf_path}: unexpected compressed instruction '{line.strip()}'"
                )
        if spec["require_rve"] and RVE_FORBIDDEN_REGS.search(operands):
            raise RuntimeError(
                f"{elf_path}: illegal RV32E register (>x15) in '{line.strip()}'"
            )
        if spec["forbid_div"] and mnemonic in DIV_MNEMONICS:
            raise RuntimeError(
                f"{elf_path}: illegal DIV/REM instruction '{line.strip()}'"
            )
        if spec["forbid_atomic"] and mnemonic.startswith(ATOMIC_PREFIXES):
            raise RuntimeError(
                f"{elf_path}: illegal atomic instruction '{line.strip()}'"
            )

    return {
        "elf_class": elf_class,
        "entry": f"0x{entry_addr:08x}",
        "flags": f"0x{flags_hex:x} ({flags_desc})",
        "ram_span_bytes": ram_span,
        "ram_limit_bytes": spec["max_ram_bytes"],
        "instructions": insn_count,
        "compressed_instructions": compressed_count,
    }


def build_zephyr_target(
    board: str,
    app: str,
    zephyr_base: Path,
    python_exe: str,
    out_root: Path,
    jobs: int,
    overlay: Path | None = None,
) -> dict:
    spec = BOARD_SPECS[board]
    prefix_name = os.environ.get(spec["prefix_env"], spec["default_prefix"])
    tool_prefix = resolve_tool_prefix(prefix_name)

    app_dir = SCRIPT_DIR / "apps" / app
    if not (app_dir / "CMakeLists.txt").is_file():
        raise RuntimeError(f"Unknown app '{app}' (missing {app_dir / 'CMakeLists.txt'})")

    build_dir = out_root / "build" / f"{board}_{app}"
    art_dir = out_root / board / app
    if build_dir.exists():
        shutil.rmtree(build_dir)
    art_dir.mkdir(parents=True, exist_ok=True)
    cache_dir = out_root / "cache"
    cache_dir.mkdir(parents=True, exist_ok=True)

    cmake_cmd = [
        "cmake",
        "-G",
        "Ninja",
        "-S",
        str(app_dir),
        "-B",
        str(build_dir),
        f"-DBOARD={board}",
        f"-DZEPHYR_MODULES={zephyr_base}",
        f"-DPython3_EXECUTABLE={python_exe}",
        f"-DUSER_CACHE_DIR={cache_dir}",
        "-DBUILD_VERSION=v4.4.2",
    ]
    if overlay is not None:
        cmake_cmd.append(f"-DDTC_OVERLAY_FILE={overlay.resolve()}")

    build_cmd = ["cmake", "--build", str(build_dir), "--parallel", str(jobs)]
    env = dict(
        os.environ,
        ZEPHYR_BASE=str(zephyr_base),
        ZEPHYR_TOOLCHAIN_VARIANT="cross-compile",
        CROSS_COMPILE=tool_prefix,
    )

    log_path = art_dir / "build.log"
    with log_path.open("w", encoding="utf-8") as log_file:
        for cmd in (cmake_cmd, build_cmd):
            subprocess.run(
                cmd,
                check=True,
                env=env,
                stdout=log_file,
                stderr=subprocess.STDOUT,
            )

    elf_src = build_dir / "zephyr" / "zephyr.elf"
    bin_src = build_dir / "zephyr" / "zephyr.bin"
    dts_src = build_dir / "zephyr" / "zephyr.dts"

    elf_dst = art_dir / "zephyr.elf"
    bin_dst = art_dir / "zephyr.bin"
    hex_dst = art_dir / "zephyr.hex"
    ihex_dst = art_dir / "zephyr.ihex"
    dts_dst = art_dir / "zephyr.dts"

    shutil.copyfile(elf_src, elf_dst)
    shutil.copyfile(bin_src, bin_dst)
    shutil.copyfile(dts_src, dts_dst)

    subprocess.run(
        [tool_prefix + "objcopy", "-O", "ihex", str(elf_dst), str(ihex_dst)],
        check=True,
    )
    hex_words = bin_to_verilog_hex32(bin_dst, hex_dst)

    allow_compressed = overlay is not None and "full" in overlay.name
    audit = verify_elf(elf_dst, tool_prefix, spec, allow_compressed=allow_compressed)

    return {
        "kind": "zephyr",
        "board": board,
        "app": app,
        "overlay": str(overlay) if overlay else None,
        "elf": str(elf_dst),
        "bin": str(bin_dst),
        "hex": str(hex_dst),
        "ihex": str(ihex_dst),
        "dts": str(dts_dst),
        "elf_bytes": elf_dst.stat().st_size,
        "bin_bytes": bin_dst.stat().st_size,
        "hex_words": hex_words,
        "sha256_elf": sha256_file(elf_dst),
        "sha256_bin": sha256_file(bin_dst),
        "audit": audit,
    }


def build_fallback_smoke(boards: list[str], out_root: Path) -> list[dict]:
    fb_dir = SCRIPT_DIR / "fallback_smoke"
    fb_out = out_root / "fallback_smoke"
    fb_out.mkdir(parents=True, exist_ok=True)
    target_map = {"ditdah_a1": "a1", "ditdah_e1": "e1", "ditdah_e2": "e2"}
    targets = [target_map[b] for b in boards]

    rv64_prefix = resolve_tool_prefix(os.environ.get("RV64_PREFIX", "riscv64-unknown-elf-"))
    rv32_prefix = resolve_tool_prefix(os.environ.get("RV32_PREFIX", "riscv32-unknown-elf-"))

    subprocess.run(
        [
            "make",
            "-C",
            str(fb_dir),
            f"OUT_DIR={fb_out}",
            f"RV64_PREFIX={rv64_prefix}",
            f"RV32_PREFIX={rv32_prefix}",
            *targets,
        ],
        check=True,
    )

    results = []
    for board in boards:
        spec = BOARD_SPECS[board]
        prefix = rv64_prefix if board == "ditdah_a1" else rv32_prefix
        elf_path = fb_out / f"{board}_smoke.elf"
        bin_path = fb_out / f"{board}_smoke.bin"
        hex_path = fb_out / f"{board}_smoke.hex"
        ihex_path = fb_out / f"{board}_smoke.ihex"
        subprocess.run(
            [prefix + "objcopy", "-O", "ihex", str(elf_path), str(ihex_path)],
            check=True,
        )
        hex_words = bin_to_verilog_hex32(bin_path, hex_path)
        audit = verify_elf(elf_path, prefix, spec)
        results.append(
            {
                "kind": "fallback_smoke",
                "board": board,
                "app": "fallback_smoke",
                "elf": str(elf_path),
                "bin": str(bin_path),
                "hex": str(hex_path),
                "ihex": str(ihex_path),
                "elf_bytes": elf_path.stat().st_size,
                "bin_bytes": bin_path.stat().st_size,
                "hex_words": hex_words,
                "sha256_elf": sha256_file(elf_path),
                "sha256_bin": sha256_file(bin_path),
                "audit": audit,
            }
        )
    return results


def parse_overlays(items: list[str]) -> dict[str, Path]:
    mapping: dict[str, Path] = {}
    for item in items:
        if "=" not in item:
            raise ValueError(f"Expected --overlay BOARD=PATH, got '{item}'")
        board, path_str = item.split("=", 1)
        mapping[board] = Path(path_str).resolve()
    return mapping


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Build Zephyr RTOS and fallback smoke images for DitDah SoC CPUs."
    )
    parser.add_argument(
        "--boards",
        nargs="+",
        choices=list(BOARD_SPECS.keys()),
        default=list(BOARD_SPECS.keys()),
    )
    parser.add_argument(
        "--apps",
        nargs="+",
        choices=["hello_world", "soc_smoke"],
        default=["hello_world", "soc_smoke"],
    )
    parser.add_argument("--zephyr-base", type=Path, default=None)
    parser.add_argument("--python", default=None)
    parser.add_argument(
        "--output",
        type=Path,
        default=SOC_REPO_ROOT / "build" / "zephyr" / "out",
    )
    parser.add_argument("--jobs", type=int, default=4)
    parser.add_argument(
        "--overlay",
        action="append",
        default=[],
        help="Optional DTS overlay in BOARD=PATH form.",
    )
    parser.add_argument(
        "--e1-full",
        action="store_true",
        help="Apply overlays/ditdah_e1_full.overlay (RV32EC + Zifencei) to ditdah_e1.",
    )
    parser.add_argument(
        "--fallback-smoke",
        action="store_true",
        help="Also build bare-metal fallback smoke images.",
    )
    parser.add_argument(
        "--fallback-only",
        action="store_true",
        help="Build only bare-metal fallback smoke images (skip Zephyr).",
    )
    args = parser.parse_args()

    out_root = args.output.resolve()
    out_root.mkdir(parents=True, exist_ok=True)
    overlays = parse_overlays(args.overlay)
    if args.e1_full and "ditdah_e1" not in overlays:
        overlays["ditdah_e1"] = SCRIPT_DIR / "overlays" / "ditdah_e1_full.overlay"

    results = []
    zephyr_base = None
    if not args.fallback_only:
        zephyr_base = discover_zephyr_base(args.zephyr_base)
        if zephyr_base is None:
            print(
                "ZEPHYR_BASE not found; set ZEPHYR_BASE or pass --zephyr-base "
                "(building fallback smoke only).",
                file=sys.stderr,
            )
            args.fallback_smoke = True
        else:
            python_exe = discover_python(args.python)
            for board in args.boards:
                for app in args.apps:
                    print(f"[build] zephyr board={board} app={app}")
                    res = build_zephyr_target(
                        board=board,
                        app=app,
                        zephyr_base=zephyr_base,
                        python_exe=python_exe,
                        out_root=out_root,
                        jobs=args.jobs,
                        overlay=overlays.get(board),
                    )
                    results.append(res)
                    a = res["audit"]
                    print(
                        f"  OK {res['elf']} "
                        f"(bin={res['bin_bytes']} B, ram={a['ram_span_bytes']} B, "
                        f"entry={a['entry']}, insns={a['instructions']})"
                    )

    if args.fallback_smoke or args.fallback_only:
        print(f"[build] fallback_smoke boards={','.join(args.boards)}")
        fb_results = build_fallback_smoke(args.boards, out_root)
        results.extend(fb_results)
        for res in fb_results:
            a = res["audit"]
            print(
                f"  OK {res['elf']} "
                f"(bin={res['bin_bytes']} B, ram={a['ram_span_bytes']} B, "
                f"entry={a['entry']}, insns={a['instructions']})"
            )

    manifest = {
        "zephyr_base": str(zephyr_base) if zephyr_base else None,
        "artifacts": results,
    }
    manifest_path = out_root / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"[done] wrote {manifest_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
