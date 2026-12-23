# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT

PYTHON       ?= python3
RV32_CC      ?= riscv32-unknown-elf-gcc
RV32_OBJCOPY ?= riscv32-unknown-elf-objcopy
RV64_CC      ?= riscv64-unknown-elf-gcc
RV64_OBJCOPY ?= riscv64-unknown-elf-objcopy
ELABORATE    ?= ditdah-soc-elaborate
SBY          ?= sby
REUSE        ?= reuse

DESIGN          ?= hetero_a1_e1_e2
ELABORATE_FLAGS ?=
BUILD_DIR       := build
SW_BUILD     := $(BUILD_DIR)/sw
SIM_SCRIPT   := targets/sim_verilator/run_sim.py
USP_MEM_REPL := tech/fpga_xilinx_usp/mem_replace/replace_memories_usp.py

.PHONY: all elaborate elaborate-all elaborate-a3 elaborate-mpw elaborate-chi-ext fpga-rtl sw-smoke sim-e1 sim-e2 sim-a1 sim-a3 sim-hetero sim-hetero-quad sim-all formal verify-bus-tla bootrom reuse-lint clean

all: sim-all formal

elaborate:
	$(ELABORATE) --design $(DESIGN) --output $(BUILD_DIR)/$(DESIGN) $(ELABORATE_FLAGS)

elaborate-all:
	$(ELABORATE) --design single_e1 --output $(BUILD_DIR)/single_e1 $(ELABORATE_FLAGS)
	$(ELABORATE) --design single_e2 --output $(BUILD_DIR)/single_e2 $(ELABORATE_FLAGS)
	$(ELABORATE) --design single_a1 --output $(BUILD_DIR)/single_a1 $(ELABORATE_FLAGS)
	$(ELABORATE) --design single_a3 --output $(BUILD_DIR)/single_a3 $(ELABORATE_FLAGS)
	$(ELABORATE) --design hetero_a1_e1_e2 --output $(BUILD_DIR)/hetero_a1_e1_e2 $(ELABORATE_FLAGS)
	$(ELABORATE) --design hetero_a3_a1_e1_e2 --output $(BUILD_DIR)/hetero_a3_a1_e1_e2 $(ELABORATE_FLAGS)

elaborate-a3:
	$(ELABORATE) --design single_a3 --output $(BUILD_DIR)/single_a3 $(ELABORATE_FLAGS)
	$(ELABORATE) --design a3_4h_chi_l3_rvv --output $(BUILD_DIR)/a3_4h_chi_l3_rvv $(ELABORATE_FLAGS)
	$(ELABORATE) --design hetero_a3_a1_e1_e2 --output $(BUILD_DIR)/hetero_a3_a1_e1_e2 $(ELABORATE_FLAGS)

elaborate-mpw:
	$(ELABORATE) --design mpw_a1_e1_e2 --output $(BUILD_DIR)/mpw_a1_e1_e2 $(ELABORATE_FLAGS)

elaborate-chi-ext:
	$(ELABORATE) --design chi_dual_cluster_axi5 --output $(BUILD_DIR)/chi_dual_cluster_axi5 $(ELABORATE_FLAGS)
	$(ELABORATE) --design chi_ext_snf_axi5 --output $(BUILD_DIR)/chi_ext_snf_axi5 $(ELABORATE_FLAGS)

fpga-rtl:
	$(ELABORATE) --design $(DESIGN) --output $(BUILD_DIR)/$(DESIGN) $(ELABORATE_FLAGS)
	$(PYTHON) $(USP_MEM_REPL) --input $(BUILD_DIR)/$(DESIGN)/rtl --output $(BUILD_DIR)/$(DESIGN)/rtl_usp

$(BUILD_DIR)/%/rtl/filelist.f:
	$(ELABORATE) --design $* --output $(BUILD_DIR)/$* $(ELABORATE_FLAGS)

$(SW_BUILD):
	mkdir -p $@

$(SW_BUILD)/smoke_e1.bin: sw/stress/smoke_e1.S sw/stress/link_e12.ld | $(SW_BUILD)
	$(RV32_CC) -march=rv32ec_zicsr -mabi=ilp32e -nostdlib -T sw/stress/link_e12.ld -o $(SW_BUILD)/smoke_e1.elf sw/stress/smoke_e1.S
	$(RV32_OBJCOPY) -O binary $(SW_BUILD)/smoke_e1.elf $@

$(SW_BUILD)/smoke_e2.bin: sw/stress/smoke_e2.S sw/stress/link_e12.ld | $(SW_BUILD)
	$(RV32_CC) -march=rv32imac_zicsr -mabi=ilp32 -nostdlib -T sw/stress/link_e12.ld -o $(SW_BUILD)/smoke_e2.elf sw/stress/smoke_e2.S
	$(RV32_OBJCOPY) -O binary $(SW_BUILD)/smoke_e2.elf $@

$(SW_BUILD)/smoke_a1.bin: sw/stress/smoke_a1.S sw/stress/link_a1.ld | $(SW_BUILD)
	$(RV64_CC) -march=rv64imac_zicsr -mabi=lp64 -nostdlib -T sw/stress/link_a1.ld -o $(SW_BUILD)/smoke_a1.elf sw/stress/smoke_a1.S
	$(RV64_OBJCOPY) -O binary $(SW_BUILD)/smoke_a1.elf $@

$(SW_BUILD)/smoke_a3.bin: sw/stress/smoke_a3.S sw/stress/link_a1.ld | $(SW_BUILD)
	$(RV64_CC) -march=rv64gcv -mabi=lp64 -nostdlib -T sw/stress/link_a1.ld -o $(SW_BUILD)/smoke_a3.elf sw/stress/smoke_a3.S
	$(RV64_OBJCOPY) -O binary $(SW_BUILD)/smoke_a3.elf $@

sw-smoke: $(SW_BUILD)/smoke_e1.bin $(SW_BUILD)/smoke_e2.bin $(SW_BUILD)/smoke_a1.bin $(SW_BUILD)/smoke_a3.bin

sim-e1: $(BUILD_DIR)/single_e1/rtl/filelist.f $(SW_BUILD)/smoke_e1.bin
	$(PYTHON) $(SIM_SCRIPT) --design single_e1 --e1-bin $(SW_BUILD)/smoke_e1.bin --expect-uart1 "E1_OK:MTIP=1"

sim-e2: $(BUILD_DIR)/single_e2/rtl/filelist.f $(SW_BUILD)/smoke_e2.bin
	$(PYTHON) $(SIM_SCRIPT) --design single_e2 --e2-bin $(SW_BUILD)/smoke_e2.bin --expect-uart2 "E2_OK:MTIP=1,RDTIME=1"

sim-a1: $(BUILD_DIR)/single_a1/rtl/filelist.f $(SW_BUILD)/smoke_a1.bin
	$(PYTHON) $(SIM_SCRIPT) --design single_a1 --a1-bin $(SW_BUILD)/smoke_a1.bin --expect-uart0 "A1_OK:MTIP=1,PLIC=1,BRIDGE=1"

sim-a3: $(BUILD_DIR)/single_a3/rtl/filelist.f $(SW_BUILD)/smoke_a3.bin
	$(PYTHON) $(SIM_SCRIPT) --design single_a3 --a3-bin $(SW_BUILD)/smoke_a3.bin --expect-uart3 "A3_OK:RVV=1,MTIP=1,PLIC=1,BRIDGE=1"

sim-hetero: $(BUILD_DIR)/hetero_a1_e1_e2/rtl/filelist.f sw-smoke
	$(PYTHON) $(SIM_SCRIPT) --design hetero_a1_e1_e2 \
		--a1-bin $(SW_BUILD)/smoke_a1.bin --e1-bin $(SW_BUILD)/smoke_e1.bin --e2-bin $(SW_BUILD)/smoke_e2.bin \
		--expect-uart0 "A1_OK:MTIP=1,PLIC=1,BRIDGE=1" \
		--expect-uart1 "E1_OK:MTIP=1" \
		--expect-uart2 "E2_OK:MTIP=1,RDTIME=1"

sim-hetero-quad: $(BUILD_DIR)/hetero_a3_a1_e1_e2/rtl/filelist.f sw-smoke
	$(PYTHON) $(SIM_SCRIPT) --design hetero_a3_a1_e1_e2 \
		--a1-bin $(SW_BUILD)/smoke_a1.bin --a3-bin $(SW_BUILD)/smoke_a3.bin \
		--e1-bin $(SW_BUILD)/smoke_e1.bin --e2-bin $(SW_BUILD)/smoke_e2.bin \
		--expect-uart0 "A1_OK:MTIP=1,PLIC=1,BRIDGE=1" \
		--expect-uart1 "E1_OK:MTIP=1" \
		--expect-uart2 "E2_OK:MTIP=1,RDTIME=1" \
		--expect-uart3 "A3_OK:RVV=1,MTIP=1,PLIC=1,BRIDGE=1"

sim-all: sim-e1 sim-e2 sim-a1 sim-a3 sim-hetero sim-hetero-quad

formal:
	$(ELABORATE) --design formal_ips --output $(BUILD_DIR)/formal_ips --formal-layers
	$(PYTHON) formal/run_formal.py --rtl-dir $(BUILD_DIR)/formal_ips/rtl --work-dir $(BUILD_DIR)/formal

verify-bus-tla:
	@if [ ! -f "$(BUILD_DIR)/formal_ips/rtl/formal/DitDahA1SocAxiRouter_Formal_Safety.sv" ]; then \
		$(ELABORATE) --design formal_ips --output $(BUILD_DIR)/formal_ips --formal-layers; \
	fi
	$(PYTHON) formal/tla/run_tla.py --work-dir $(BUILD_DIR)/tla
	$(PYTHON) -m unittest test/test_bus_stress.py -v

bootrom:
	$(PYTHON) sw/bootrom/gen_bootrom.py --harts 4 --vlen 256 --sv48 --ram-mb 40 --clk-hz 40000000 --output-dir $(BUILD_DIR)/bootrom_4h

reuse-lint:
	$(REUSE) lint

clean:
	rm -rf $(BUILD_DIR)
