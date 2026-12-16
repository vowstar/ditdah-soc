# Generic ASIC Implementation Contract

All private PDK, standard-cell library, and SRAM macro paths are supplied via
environment variables outside version control:

- `TECH_PDK_DIR`: Target technology rules, interconnect decks, and physical views.
- `TECH_LIB_DIR`: Characterized standard-cell timing and physical libraries.
- `SRAM_LIB_DIR`: Compiled SRAM macro timing, physical, and DFT library views.

## Flow Boundaries

1. Inventory and replace every CIRCT behavioral `StorageArray` and
   `DitDahE2Sram` module using
   `tech/asic_generic/mem_replace/replace_memories_asic.py` before synthesis.
2. Bind `DitDahAsicIcg`, `DitDahAsicClockMux`, `DitDahAsicResetSync`, and
   `DitDahAsicCdcSync2` to target-technology cells via a mapping file outside
   this repository.
3. Apply `tech/asic_generic/constraints/generic.sdc` with target clock periods
   and I/O budgets overridden by the MPW tapeout package.
