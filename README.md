# DitDah-SoC

T1-style Nix, Zaozi, and Syntheke RISC-V SoC integration repository composing
DitDah-A1 (RV64GC/RVA23), DitDah-E1 (RV32EC), and DitDah-E2 (RV32IMC/B) from
pinned Git submodules with zero generated artifacts committed to Git.

## Repository Layout

- `deps/`: Pinned Git submodules (`ditdah-a1`, `ditdah-e1`, `ditdah-e2`).
- `designs/`: Declarative TOML design manifests (`single_a1`, `single_e1`,
  `single_e2`, `hetero_a1_e1_e2`, `vu13p_4h_rvv_stress`).
- `soc/src/`: Pure Zaozi/Syntheke Scala sources — unified protocols
  (`protocols/`), SoC IPs with Formal DV layers (`ip/`), processor subsystems
  (`subsystems/`), SoC topologies (`socs/`), and CLI elaborator (`elaborator/`).
- `nix/` & `flake.nix`: Reproducible Zaozi/Syntheke/CIRCT/Verilator/Yosys/SBY
  development shell and per-design elaboration apps.
- `tech/`: Irreducible technology contracts (`fpga_xilinx_usp/`,
  `fpga_anlogic/`, `asic_generic/`) delegating FPGA `StorageArray` replacement
  to `deps/ditdah-a1/scripts/replace_memories_fpga.py`.
- `targets/`: Irreducible execution shells (`sim_verilator/`,
  `fpga_vu13p_pcie/`, `asic_mpw_template/`) consuming `build/<design>/rtl/`.
- `formal/`: SymbiYosys + `yosys-slang` runners over Syntheke-generated RTL
  and separated `Formal` DV layers.
- `sw/`: Bare-metal smoke tests (`stress/`), A1 bootrom generator (`bootrom/`),
  Zephyr RTOS integration (`zephyr/`), and Linux notes (`linux/`).

## Quick Start

```bash
git submodule update --init
nix develop

make elaborate DESIGN=hetero_a1_e1_e2   # Syntheke -> firld -> firtool -> build/
make sim-all                             # Elaborate + Verilator sim all 4 SoCs
make formal                              # Run SBY proofs on generated RTL + Formal layers
make fpga-rtl DESIGN=vu13p_4h_rvv_stress # Elaborate + USP BRAM/URAM memory replacement
make reuse-lint                          # Verify REUSE 3.3 licensing compliance
```

Per-design Nix apps are also exposed directly:

```bash
nix run .#single-a1
nix run .#single-e1
nix run .#single-e2
nix run .#hetero-a1-e1-e2
nix run .#vu13p-4h-rvv-stress
```

## Memory Map Summary

- **A1 domain**: BootROM `0x0001_0000` (64 KiB), ACLINT `0x0200_0000` (64 KiB),
  PLIC `0x0c00_0000` (64 MiB), UART0 `0x1000_0000`, StressGen `0x1001_0000`,
  UartBridge `0x1002_0000`, Main RAM `0x8000_0000`.
- **E1 / E2 domains**: Local SRAM `0x0000_0000` (128 KiB), CLINT timer
  `0x0200_0000` (64 KiB), NS16550A UART1/UART2 `0x1000_0000` (4 KiB).

## License

MIT. See [LICENSE](LICENSE).
