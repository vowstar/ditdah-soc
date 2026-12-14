# Generic ASIC Implementation Contract

All private PDK, standard-cell library, and SRAM macro paths are supplied via
environment variables outside version control:

- `TECH_PDK_DIR`: Foundry technology rules, interconnect decks, and physical views.
- `TECH_LIB_DIR`: Characterized standard-cell and compiled SRAM timing/physical libraries.

## Flow Boundaries

1. Inventory and replace every CIRCT behavioral `StorageArray` using
   `tech/asic_generic/mem_replace/replace_memories_asic.py` before synthesis.
2. Bind `DitDahAsicIcg`, `DitDahAsicResetSync`, and `DitDahAsicCdcSync2` to
   foundry cells via a target-specific mapping file outside this repository.
3. Apply `tech/asic_generic/constraints/generic.sdc` with target clock period
   and I/O budgets overridden by the MPW tapeout package.
