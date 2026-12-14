# ASIC MPW Target Template

`rtl/DitDahMpWTopTemplate.sv` instantiates `DitDahSocHeteroA1E1E2` with
technology-independent reset synchronization from `tech/asic_generic/primitives/`.

Before tapeout synthesis:

1. Export `TECH_PDK_DIR` and `TECH_LIB_DIR` in your local environment.
2. Run `tech/asic_generic/mem_replace/replace_memories_asic.py` to inventory
   all logical memories and substitute compiled SRAM macros.
3. Map `DitDahAsicIcg`, `DitDahAsicResetSync`, and `DitDahAsicCdcSync2` to
   foundry standard cells and constrain with `tech/asic_generic/constraints/generic.sdc`.
