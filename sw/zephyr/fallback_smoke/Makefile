# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

OUT_DIR ?= ../../../build/zephyr/fallback_smoke
RV64_PREFIX ?= riscv64-unknown-elf-
RV32_PREFIX ?= riscv32-unknown-elf-

COMMON_CFLAGS := -Os -ffreestanding -fno-builtin -nostdlib -Wall -Wextra -Werror

.PHONY: all clean a1 e1 e2

all: a1 e1 e2

$(OUT_DIR):
	mkdir -p $(OUT_DIR)

a1: $(OUT_DIR)
	$(RV64_PREFIX)gcc $(COMMON_CFLAGS) \
		-march=rv64imac_zicsr_zifencei -mabi=lp64 -mcmodel=medany \
		-DDITDAH_CPU_NAME=\"ditdah_a1\" -DDITDAH_HAS_PLIC=1 \
		-T link_a1.ld start.S smoke.c -o $(OUT_DIR)/ditdah_a1_smoke.elf
	$(RV64_PREFIX)objcopy -O binary $(OUT_DIR)/ditdah_a1_smoke.elf $(OUT_DIR)/ditdah_a1_smoke.bin

e1: $(OUT_DIR)
	$(RV32_PREFIX)gcc $(COMMON_CFLAGS) \
		-march=rv32e_zicsr_zba_zmmul -mabi=ilp32e -mcmodel=medlow \
		-DDITDAH_CPU_NAME=\"ditdah_e1\" -DDITDAH_HAS_PLIC=0 \
		-T link_e1_e2.ld start.S smoke.c -o $(OUT_DIR)/ditdah_e1_smoke.elf
	$(RV32_PREFIX)objcopy -O binary $(OUT_DIR)/ditdah_e1_smoke.elf $(OUT_DIR)/ditdah_e1_smoke.bin

e2: $(OUT_DIR)
	$(RV32_PREFIX)gcc $(COMMON_CFLAGS) \
		-march=rv32imac_zicntr_zicsr_zifencei_zba_zbb_zbs -mabi=ilp32 -mcmodel=medlow \
		-DDITDAH_CPU_NAME=\"ditdah_e2\" -DDITDAH_HAS_PLIC=0 \
		-T link_e1_e2.ld start.S smoke.c -o $(OUT_DIR)/ditdah_e2_smoke.elf
	$(RV32_PREFIX)objcopy -O binary $(OUT_DIR)/ditdah_e2_smoke.elf $(OUT_DIR)/ditdah_e2_smoke.bin

clean:
	rm -rf $(OUT_DIR)
