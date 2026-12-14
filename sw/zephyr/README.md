<!-- SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> -->
<!-- SPDX-License-Identifier: MIT -->

# DitDah-SoC Zephyr RTOS Support

Out-of-tree Zephyr RTOS board definitions, devicetree overlays, smoke applications, and bare-metal fallback images for the three DitDah SoC processors.

## Supported Boards

| Board | ISA / ABI | Memory | Timer | Interrupts | Console (NS16550A, 40 MHz, 115200, `reg-shift=2`) |
| --- | --- | --- | --- | --- | --- |
| `ditdah_a1` | `rv64imac_zicsr_zifencei` (`lp64`) | RAM `0x8000_0000` (2 MiB default) | CLINT `0x0200_0000` (1 MHz) | PLIC `0x0c00_0000` (16 sources) | UART0 `0x1000_0000` (PLIC IRQ 1) |
| `ditdah_e1` | `rv32e_zicsr_zba_zmmul` (`ilp32e`) | SRAM `0x0000_0000` (128 KiB) | CLINT `0x0200_0000` (1 MHz) | Direct M-mode | UART1 `0x1000_0000` |
| `ditdah_e2` | `rv32imc_zicntr_zicsr_zifencei` (`ilp32`) | SRAM `0x0000_0000` (128 KiB) | CLINT `0x0200_0000` (1 MHz) | Direct M-mode | UART2 `0x1000_0000` |

Optional devicetree overlays under `overlays/`:
- `ditdah_a1_ddr4.overlay`: expands `ditdah_a1` RAM to 64 MiB.
- `ditdah_e1_full.overlay`: enables `C` and `Zifencei` for the full DitDah-E1 profile.
- `ditdah_e2_default.overlay`: restricts `ditdah_e2` to `rv32imc_zicntr_zicsr_zifencei`.

## Building

Requires a Zephyr 4.x checkout (`ZEPHYR_BASE`), CMake, Ninja, `dtc`, Python 3 (`pyyaml`, `pyelftools`, `packaging`, `pykwalify`), and RISC-V GCC (`riscv64-unknown-elf-` / `riscv32-unknown-elf-`).

```sh
ZEPHYR_BASE=/path/to/zephyr python3 sw/zephyr/build_zephyr_soc.py \
  --output build/zephyr/out --fallback-smoke
```

Use `--e1-full` to build `ditdah_e1` with `overlays/ditdah_e1_full.overlay`, or `--fallback-only` to build bare-metal RISC-V smoke images without `ZEPHYR_BASE`.

Each target emits `zephyr.elf`, `zephyr.bin`, `zephyr.hex` (32-bit little-endian words for `$readmemh`), `zephyr.ihex`, and `zephyr.dts`, followed by ELF header, RAM footprint, and ISA/register legality verification.
