# ASIC MPW Target Template

`rtl/DitDahMpWTopTemplate.sv` instantiates `DitDahSocHeteroA1E1E2` (elaborated
via `make elaborate DESIGN=mpw_a1_e1_e2`) with an IEEE 1149.1 JTAG daisy-chain
(`A1 -> E1 -> E2`), cold/warm reset synchronizers, DFT clock muxes, per-core
`DitDahAsicIcg` clock gating with synchronous always-on wake domains, RTC tick
synchronization, bring-up straps, and status pads from
`tech/asic_generic/primitives/`.

Before tapeout synthesis:

1. Export `TECH_PDK_DIR`, `TECH_LIB_DIR`, and `SRAM_LIB_DIR` in your local
   environment.
2. Run `make elaborate DESIGN=mpw_a1_e1_e2` and run
   `tech/asic_generic/mem_replace/replace_memories_asic.py` with
   `--emit-wrappers` and `--dft-manifest` (plus an external `--macro-map`) to
   substitute compiled SRAM macros and emit the memory-BIST filelist.
3. Map `DitDahAsicIcg`, `DitDahAsicClockMux`, `DitDahA1ClockMux`,
   `DitDahAsicResetSync`, and `DitDahAsicCdcSync2` to target-technology
   standard cells and constrain with `tech/asic_generic/constraints/generic.sdc`.
