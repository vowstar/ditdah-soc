# DitDah-SoC

DitDah-SoC is a modular RISC-V System-on-Chip integration platform composing DitDah-A3 (RVA23S64 4-wide OoO), DitDah-A1 (RV64GC/RVA23), DitDah-E1 (RV32EC), and DitDah-E2 (RV32IMC/B) from pinned Git submodules.
All SoC topologies, interconnects, and peripherals are elaborated on demand with zero generated RTL committed to Git.

## SoC Designs

| Design | Processors | Interconnect & Memory | Peripherals & Target |
| --- | --- | --- | --- |
| `single_a1` | 1× DitDah-A1 (RV64GC) | AXI4 (64b) | ACLINT, PLIC, NS16550A UART0, StressGen |
| `single_a3` | 1× DitDah-A3 (RVA23S64 OoO, Sv48, H, RVV 128b) | AXI4 (128b), 32 KiB L1I/L1D | CLINT, PLIC, NS16550A UART3, StressGen, UartBridge |
| `a3_4h_chi_l3_rvv` | 4× DitDah-A3 (RVA23S64 OoO, Sv48, H, RVV 256b) | AMBA 5 CHI-E Crossbar (256b), 128 KiB L2, 512 KiB L3, AXI5 (128b) | BootROM, CLINT, PLIC, ECC/RERI, JTAG, UART0, Coherent DMA StressGen |
| `single_e1` | 1× DitDah-E1 (RV32EC) | AXI4-Lite (32b), 128 KiB SRAM | CLINT timer, NS16550A UART1, JTAG |
| `single_e2` | 1× DitDah-E2 (RV32IMC/B) | AXI4-Lite (32b), 128 KiB SRAM | CLINT timer, NS16550A UART2 |
| `hetero_a1_e1_e2` | DitDah-A1 + E1 + E2 | AMBA 5 CHI-E + AXI4/AXI4-Lite | 3× UART, UartBridge, ACLINT, PLIC, StressGen |
| `hetero_a3_a1_e1_e2` | DitDah-A3 + A1 + E1 + E2 | AXI4 (128b A3) + CHI-E/AXI4 (A1) + AXI4-Lite (E1/E2) | 4× UART, UartBridge, CLINT/ACLINT, 2× PLIC, 2× StressGen |
| `vu13p_4h_rvv_stress` | 4× DitDah-A1 (RVA23, RVV 256b, H) | AMBA 5 CHI-E Crossbar (256b) | BootROM, ACLINT, PLIC, UART0, Coherent DMA StressGen |
| `chi_dual_cluster_axi5` | 2× DitDah-A1 Clusters | External CHI-E (`ExposeCoherentPeer` + `ExposeRnf`) + AXI5 L1 | `AWATOP`, `AWAKEUP`, poison, Crossbar/Ring |
| `chi_ext_snf_axi5` | 2-Hart DitDah-A1 | External CHI-E (`ExposeSnf`) + External SN-F AXI5 L1 | `AWATOP`, `AWAKEUP`, poison |

## Boot Verification

### Linux 6.18.65 SMP + RVV 1.0 + KVM (4-Hart DitDah-A1 on XCVU13P @ 40 MHz)

![Linux 6.18.65 SMP, RVV 1.0, and KVM boot on DitDah-A1 XCVU13P](doc/linux_boot.png)

### Zephyr OS v4.4.2 (Heterogeneous A1 + E1 + E2 RTL Simulation & XCVU13P FPGA)

![Zephyr OS v4.4.2 concurrent 3-CPU and FPGA boot on DitDah-SoC](doc/zephyr_boot.png)

## Quick Start

```bash
git submodule update --init
nix develop

make elaborate DESIGN=hetero_a3_a1_e1_e2 # Elaborate quad-family SoC RTL under build/
make elaborate-a3                        # Elaborate single_a3, a3_4h_chi_l3_rvv, hetero_a3_a1_e1_e2
make sim-a3                              # Verilator simulation for single_a3 (RVV 1.0 + CLINT + PLIC)
make sim-hetero-quad                     # Verilator simulation for quad-family A3 + A1 + E1 + E2 SoC
make sim-all                             # Verilator simulation across all core SoCs
make formal                              # SymbiYosys proofs over Formal DV layers
make fpga-rtl DESIGN=vu13p_4h_rvv_stress # Elaborate + UltraScale+ BRAM replacement
make elaborate-chi-ext                   # Elaborate external CHI-E + AXI5 L1 SoCs
make reuse-lint                          # Verify REUSE 3.3 licensing compliance
```

Per-design Nix apps are available: `nix run .#single-a1`, `nix run .#single-a3`, `nix run .#a3-4h-chi-l3-rvv`, `nix run .#single-e1`, `nix run .#single-e2`, `nix run .#hetero-a1-e1-e2`, `nix run .#hetero-a3-a1-e1-e2`, and `nix run .#vu13p-4h-rvv-stress`.

## Repository Layout

- `deps/`: Pinned Git submodules (`ditdah-a1`, `ditdah-a3`, `ditdah-e1`, `ditdah-e2`).
- `designs/`: Declarative TOML manifests for each SoC configuration.
- `soc/src/`: Protocol contracts (`protocols/`), SoC IPs with Formal DV layers (`ip/`), processor subsystems (`subsystems/`), SoC topologies (`socs/`), and CLI elaborator (`elaborator/`).
- `tech/`: Technology adapters (`fpga_xilinx_usp/`, `fpga_anlogic/`, `asic_generic/`) for target-safe memory replacement.
- `targets/`: Execution harnesses (`sim_verilator/`, `fpga_vu13p_pcie/`, `asic_mpw_template/`) consuming `build/<design>/rtl/`.
- `formal/`: SymbiYosys + `yosys-slang` runners over elaborated RTL and separated `Formal` DV layers.
- `sw/`: Bare-metal smoke/stress firmware (`stress/`), BootROM (`bootrom/`), Zephyr boards/apps (`zephyr/`), and Linux support (`linux/`).

## Memory Map

- **DitDah-A3 domain**: BootROM `0x0001_0000` (64 KiB), CLINT `0x0200_0000` (64 KiB), RERI `0x0201_0000` (4 KiB, cluster), PLIC `0x0c00_0000` (64 MiB), UART3/UART0 `0x1000_0000`, StressGen `0x1001_0000`, UartBridge `0x1002_0000`, Main RAM `0x8000_0000`.
- **DitDah-A1 domain**: BootROM `0x0001_0000` (64 KiB), ACLINT `0x0200_0000` (64 KiB), PLIC `0x0c00_0000` (64 MiB), UART0 `0x1000_0000`, StressGen `0x1001_0000`, UartBridge `0x1002_0000`, Main RAM `0x8000_0000`.
- **DitDah-E1 / DitDah-E2 domains**: Local SRAM `0x0000_0000` (128 KiB), CLINT timer `0x0200_0000` (64 KiB), NS16550A UART1/UART2 `0x1000_0000` (4 KiB).

## License

Project code uses [MIT](LICENSE). See [REUSE.toml](REUSE.toml).

## Credits

- [DitDah-A3](https://github.com/vowstar/ditdah-a3), [DitDah-A1](https://github.com/vowstar/ditdah-a1), [DitDah-E1](https://github.com/vowstar/ditdah-e1), and [DitDah-E2](https://github.com/vowstar/ditdah-e2): integrated RISC-V processor cores.
- [Zaozi](https://github.com/xinpian-tech/zaozi) and [CHIPS Alliance T1](https://github.com/chipsalliance/t1): hardware generation framework, Syntheke composition, and Nix packaging workflow.
- [Linux](https://www.kernel.org/), [OpenSBI](https://github.com/riscv-software-src/opensbi), and [Zephyr](https://github.com/zephyrproject-rtos/zephyr): operating system and firmware verification targets.
