#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""End-to-end Verilator integration tests for DitDahMpWTopTemplate with full elaborated MPW RTL."""

from __future__ import annotations

import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

REPO_ROOT = Path(__file__).resolve().parent.parent
MPW_RTL_DIR = REPO_ROOT / "build/mpw_a1_e1_e2/rtl"
PRIMITIVES_SV = REPO_ROOT / "tech/asic_generic/primitives/DitDahAsicPrimitives.sv"
MPW_TOP_SV = REPO_ROOT / "targets/asic_mpw_template/rtl/DitDahMpWTopTemplate.sv"
SRAM_REPL_SCRIPT = REPO_ROOT / "tech/asic_generic/mem_replace/replace_memories_asic.py"


def read_mpw_filelist(rtl_dir: Path) -> list[Path]:
    fl = rtl_dir / "filelist.f"
    if not fl.is_file():
        raise FileNotFoundError(
            f"Missing {fl}; run 'ditdah-soc-elaborate --design mpw_a1_e1_e2 --output build/mpw_a1_e1_e2' first."
        )
    out: list[Path] = []
    for raw in fl.read_text(encoding="utf-8").splitlines():
        entry = raw.strip()
        if not entry or entry.startswith(("layers-", "ref_")) or entry.endswith("_DV.sv") or "_Formal" in entry:
            continue
        p = rtl_dir / entry
        if p.suffix in (".sv", ".v"):
            out.append(p)
    return out


def generate_mpw_introspection_header(root_header: Path, out_header: Path) -> None:
    text = root_header.read_text(encoding="utf-8")
    lane_pat = re.compile(
        r"VlUnpacked<(?:::)?CData(?:/\*[^*]*\*/)?,\s*(\d+)>\s+([A-Za-z0-9_]*sram32_lane([0-3])_ext__DOT__Memory)\s*;"
    )
    e1_lanes: dict[int, tuple[str, int]] = {}
    e2_lanes: dict[int, tuple[str, int]] = {}
    for m in lane_pat.finditer(text):
        depth = int(m.group(1))
        member = m.group(2)
        lane = int(m.group(3))
        if "e2_sram" in member:
            e2_lanes[lane] = (member, depth)
        elif "e1_sram" in member:
            e1_lanes[lane] = (member, depth)

    if len(e1_lanes) != 4 or len(e2_lanes) != 4:
        raise RuntimeError(f"Failed to locate E1/E2 SRAM lanes in {root_header}: e1={len(e1_lanes)}, e2={len(e2_lanes)}")

    icg_members: dict[str, str] = {}
    for core in ("a1", "e1", "e2"):
        m = re.search(rf"CData(?:/\*[^*]*\*/)?\s+([A-Za-z0-9_]*u_{core}_icg__DOT__en_latch_q)\s*;", text)
        if not m:
            raise RuntimeError(f"Failed to locate u_{core}_icg en_latch_q in {root_header}")
        icg_members[core] = m.group(1)

    def emit_preload(name: str, lanes: dict[int, tuple[str, int]]) -> str:
        return "\n".join([
            f"template <typename T> inline void {name}(T* top, const std::vector<uint32_t>& words, size_t byte_off = 0) {{",
            "    auto* r = top->rootp;",
            f"    const size_t max_bytes = {lanes[0][1]}u * 4u;",
            "    for (size_t i = 0; i < words.size(); ++i) {",
            "        const uint32_t v = words[i];",
            "        for (size_t b = 0; b < 4; ++b) {",
            "            const size_t addr = byte_off + i * 4u + b;",
            "            if (addr >= max_bytes) return;",
            "            const size_t w = addr >> 2;",
            "            const uint8_t byte_val = static_cast<uint8_t>((v >> (8u * b)) & 0xffu);",
            "            switch (addr & 3u) {",
            f"                case 0: r->{lanes[0][0]}[w] = byte_val; break;",
            f"                case 1: r->{lanes[1][0]}[w] = byte_val; break;",
            f"                case 2: r->{lanes[2][0]}[w] = byte_val; break;",
            f"                case 3: r->{lanes[3][0]}[w] = byte_val; break;",
            "            }",
            "        }",
            "    }",
            "}",
        ])

    lines = [
        "#pragma once",
        "#include <cstddef>",
        "#include <cstdint>",
        "#include <vector>",
        emit_preload("preload_e1_words", e1_lanes),
        emit_preload("preload_e2_words", e2_lanes),
        "template <typename T> inline uint8_t icg_a1_en(T* top) { return top->rootp->" + icg_members["a1"] + "; }",
        "template <typename T> inline uint8_t icg_e1_en(T* top) { return top->rootp->" + icg_members["e1"] + "; }",
        "template <typename T> inline uint8_t icg_e2_en(T* top) { return top->rootp->" + icg_members["e2"] + "; }",
        "",
    ]
    out_header.write_text("\n".join(lines), encoding="utf-8")


MPW_INTEGRATION_TB_CPP = r"""
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <iomanip>
#include <iostream>
#include <string>
#include <vector>
#include "VDitDahMpWTopTemplate.h"
#include "VDitDahMpWTopTemplate___024root.h"
#include "verilated.h"
#include "mpw_introspect.h"

namespace {

constexpr uint32_t ID_A1 = 0xA1000001u;
constexpr uint32_t ID_E1 = 0xE1000001u;
constexpr uint32_t ID_E2 = 0xE2000001u;

constexpr uint8_t IR_IDCODE = 0x01u;
constexpr uint8_t IR_DTMCS  = 0x10u;
constexpr uint8_t IR_DMI    = 0x11u;
constexpr uint8_t IR_BYPASS = 0x1Fu;

constexpr uint8_t DMI_DMCONTROL = 0x10u;
constexpr uint8_t DMI_DMSTATUS  = 0x11u;
constexpr uint8_t DMI_DATA0     = 0x04u;
constexpr uint8_t DMI_COMMAND   = 0x17u;

// Minimal RV32I/RV64I instruction encoders (no external toolchain required)
constexpr uint32_t enc_lui(uint32_t rd, uint32_t imm20) {
    return ((imm20 & 0xFFFFFu) << 12) | ((rd & 0x1Fu) << 7) | 0x37u;
}
constexpr uint32_t enc_auipc(uint32_t rd, uint32_t imm20) {
    return ((imm20 & 0xFFFFFu) << 12) | ((rd & 0x1Fu) << 7) | 0x17u;
}
constexpr uint32_t enc_addi(uint32_t rd, uint32_t rs1, int32_t imm12) {
    return ((static_cast<uint32_t>(imm12) & 0xFFFu) << 20) | ((rs1 & 0x1Fu) << 15) | ((rd & 0x1Fu) << 7) | 0x13u;
}
constexpr uint32_t enc_sw(uint32_t rs1, uint32_t rs2, int32_t imm12) {
    uint32_t u = static_cast<uint32_t>(imm12) & 0xFFFu;
    return ((u >> 5) << 25) | ((rs2 & 0x1Fu) << 20) | ((rs1 & 0x1Fu) << 15) | (2u << 12) | ((u & 0x1Fu) << 7) | 0x23u;
}
constexpr uint32_t enc_sd(uint32_t rs1, uint32_t rs2, int32_t imm12) {
    uint32_t u = static_cast<uint32_t>(imm12) & 0xFFFu;
    return ((u >> 5) << 25) | ((rs2 & 0x1Fu) << 20) | ((rs1 & 0x1Fu) << 15) | (3u << 12) | ((u & 0x1Fu) << 7) | 0x23u;
}
constexpr uint32_t enc_csrrw(uint32_t rd, uint32_t csr, uint32_t rs1) {
    return ((csr & 0xFFFu) << 20) | ((rs1 & 0x1Fu) << 15) | (1u << 12) | ((rd & 0x1Fu) << 7) | 0x73u;
}
constexpr uint32_t enc_csrrs(uint32_t rd, uint32_t csr, uint32_t rs1) {
    return ((csr & 0xFFFu) << 20) | ((rs1 & 0x1Fu) << 15) | (2u << 12) | ((rd & 0x1Fu) << 7) | 0x73u;
}
constexpr uint32_t enc_csrrsi(uint32_t rd, uint32_t csr, uint32_t uimm5) {
    return ((csr & 0xFFFu) << 20) | ((uimm5 & 0x1Fu) << 15) | (6u << 12) | ((rd & 0x1Fu) << 7) | 0x73u;
}
constexpr uint32_t enc_jal(uint32_t rd, int32_t off) {
    uint32_t u = static_cast<uint32_t>(off);
    uint32_t b20   = (u >> 20) & 1u;
    uint32_t b10_1 = (u >> 1) & 0x3FFu;
    uint32_t b11   = (u >> 11) & 1u;
    uint32_t b19_12 = (u >> 12) & 0xFFu;
    return (b20 << 31) | (b10_1 << 21) | (b11 << 20) | (b19_12 << 12) | ((rd & 0x1Fu) << 7) | 0x6Fu;
}
constexpr uint32_t INSN_WFI  = 0x10500073u;
constexpr uint32_t INSN_MRET = 0x30200073u;

struct VirtualUartRx {
    uint32_t bit_ticks;
    int state = 0;
    uint32_t cnt = 0;
    int bit = 0;
    uint8_t byte = 0;
    std::string captured;

    explicit VirtualUartRx(uint32_t clk_hz = 40000000u, uint32_t baud = 115200u)
        : bit_ticks((clk_hz + baud / 2u) / baud) {}

    void reset() {
        state = 0;
        cnt = 0;
        bit = 0;
        byte = 0;
        captured.clear();
    }

    void step(uint8_t tx) {
        switch (state) {
            case 0:
                if (!tx) { state = 1; cnt = bit_ticks / 2u; }
                break;
            case 1:
                if (cnt > 0) --cnt;
                else if (!tx) { state = 2; bit = 0; byte = 0; cnt = bit_ticks - 1u; }
                else state = 0;
                break;
            case 2:
                if (cnt > 0) --cnt;
                else {
                    byte |= static_cast<uint8_t>((tx & 1u) << bit);
                    cnt = bit_ticks - 1u;
                    if (++bit == 8) state = 3;
                }
                break;
            case 3:
                if (cnt > 0) --cnt;
                else {
                    if (tx) captured.push_back(static_cast<char>(byte));
                    state = 0;
                }
                break;
        }
    }
};

struct Axi4Mem {
    static constexpr uint64_t ROM_BASE = 0x00010000ULL;
    static constexpr uint64_t ROM_SIZE = 0x00010000ULL;
    static constexpr uint64_t RAM_BASE = 0x80000000ULL;
    static constexpr uint64_t RAM_SIZE = 0x00100000ULL;

    std::vector<uint8_t> rom;
    std::vector<uint8_t> ram;

    bool w_active = false, b_valid = false, r_active = false;
    uint64_t w_addr = 0, r_addr = 0, r_data = 0;
    uint32_t w_id = 0, r_id = 0;
    uint8_t w_size = 3, w_burst = 1, w_len = 0, w_rem = 0, b_resp = 0;
    uint8_t r_size = 3, r_burst = 1, r_len = 0, r_rem = 0, r_resp = 0;

    Axi4Mem() : rom(ROM_SIZE, 0), ram(RAM_SIZE, 0) {}

    void load_ram_words(const std::vector<uint32_t>& words, size_t byte_off = 0) {
        for (size_t i = 0; i < words.size(); ++i) {
            uint32_t v = words[i];
            for (size_t b = 0; b < 4; ++b) {
                size_t pos = byte_off + i * 4u + b;
                if (pos < ram.size()) ram[pos] = static_cast<uint8_t>((v >> (8u * b)) & 0xFFu);
            }
        }
    }

    static uint64_t next_beat(uint64_t addr, uint8_t size, uint8_t burst, uint8_t len) {
        uint64_t step = 1ULL << size;
        if (burst == 1) return addr + step;
        if (burst == 2) {
            uint64_t mask = ((static_cast<uint64_t>(len) + 1ULL) * step) - 1ULL;
            return (addr & ~mask) | ((addr + step) & mask);
        }
        return addr;
    }

    uint64_t read_u64(uint64_t addr, uint8_t& resp) const {
        uint64_t aligned = addr & ~7ULL;
        const uint8_t* ptr = nullptr;
        if (aligned >= RAM_BASE && (aligned - RAM_BASE + 8) <= RAM_SIZE) {
            ptr = &ram[aligned - RAM_BASE];
            resp = 0;
        } else if (aligned >= ROM_BASE && (aligned - ROM_BASE + 8) <= ROM_SIZE) {
            ptr = &rom[aligned - ROM_BASE];
            resp = 0;
        } else {
            resp = 2;
            return 0;
        }
        uint64_t v = 0;
        for (int b = 0; b < 8; ++b) v |= static_cast<uint64_t>(ptr[b]) << (8 * b);
        return v;
    }

    uint8_t write_u64(uint64_t addr, uint64_t data, uint8_t strb) {
        uint64_t aligned = addr & ~7ULL;
        if (aligned >= RAM_BASE && (aligned - RAM_BASE + 8) <= RAM_SIZE) {
            uint8_t* ptr = &ram[aligned - RAM_BASE];
            for (int b = 0; b < 8; ++b) {
                if (strb & (1u << b)) ptr[b] = static_cast<uint8_t>((data >> (8 * b)) & 0xFFu);
            }
            return 0;
        }
        return 2;
    }

    void drive(VDitDahMpWTopTemplate& dut) const {
        dut.pad_mem_awready = (!w_active && !b_valid) ? 1 : 0;
        dut.pad_mem_wready  = w_active ? 1 : 0;
        dut.pad_mem_bvalid  = b_valid ? 1 : 0;
        dut.pad_mem_bid     = w_id;
        dut.pad_mem_bresp   = b_resp;
        dut.pad_mem_arready = (!r_active) ? 1 : 0;
        dut.pad_mem_rvalid  = r_active ? 1 : 0;
        dut.pad_mem_rid     = r_id;
        dut.pad_mem_rdata   = r_data;
        dut.pad_mem_rresp   = r_resp;
        dut.pad_mem_rlast   = (r_active && r_rem == 0) ? 1 : 0;
    }

    void on_posedge(VDitDahMpWTopTemplate& dut) {
        if (!dut.pad_por_rst_n_i || !dut.pad_sys_rst_n_i) {
            w_active = b_valid = r_active = false;
            return;
        }
        if (b_valid && dut.pad_mem_bready) b_valid = false;
        if (!w_active && !b_valid && dut.pad_mem_awvalid) {
            w_active = true;
            w_addr = dut.pad_mem_awaddr;
            w_id = dut.pad_mem_awid;
            w_size = dut.pad_mem_awsize;
            w_burst = dut.pad_mem_awburst;
            w_len = w_rem = dut.pad_mem_awlen;
            b_resp = 0;
        } else if (w_active && dut.pad_mem_wvalid) {
            uint8_t wr = write_u64(w_addr, dut.pad_mem_wdata, dut.pad_mem_wstrb);
            if (wr != 0) b_resp = wr;
            if (dut.pad_mem_wlast || w_rem == 0) { w_active = false; b_valid = true; }
            else { w_addr = next_beat(w_addr, w_size, w_burst, w_len); --w_rem; }
        }
        if (!r_active && dut.pad_mem_arvalid) {
            r_active = true;
            r_addr = dut.pad_mem_araddr;
            r_id = dut.pad_mem_arid;
            r_size = dut.pad_mem_arsize;
            r_burst = dut.pad_mem_arburst;
            r_len = r_rem = dut.pad_mem_arlen;
            r_data = read_u64(r_addr, r_resp);
        } else if (r_active && dut.pad_mem_rready) {
            if (r_rem == 0) r_active = false;
            else {
                r_addr = next_beat(r_addr, r_size, r_burst, r_len);
                --r_rem;
                r_data = read_u64(r_addr, r_resp);
            }
        }
    }
};

struct MpwHarness {
    VDitDahMpWTopTemplate dut;
    Axi4Mem mem;
    VirtualUartRx uart0, uart1, uart2;

    MpwHarness() {
        dut.pad_clk_i          = 0;
        dut.pad_por_rst_n_i    = 0;
        dut.pad_sys_rst_n_i    = 0;
        dut.pad_rtc_clk_i      = 0;
        dut.pad_rtc_sel_i      = 0;
        dut.pad_test_mode_i    = 0;
        dut.pad_scan_en_i      = 0;
        dut.pad_cg_bypass_i    = 0;
        dut.pad_boot_sel_i     = 0;
        dut.pad_resethaltreq_i = 0;
        dut.pad_nmi_i          = 0;
        dut.pad_uart0_rxd_i    = 1;
        dut.pad_uart1_rxd_i    = 1;
        dut.pad_uart2_rxd_i    = 1;
        dut.pad_jtag_tck_i     = 0;
        dut.pad_jtag_trst_n_i  = 1;
        dut.pad_jtag_tms_i     = 0;
        dut.pad_jtag_tdi_i     = 0;
        mem.drive(dut);
        dut.eval();
    }

    void step_sys(int cycles = 1) {
        for (int i = 0; i < cycles; ++i) {
            mem.drive(dut);
            dut.pad_clk_i = 0;
            dut.eval();
            mem.on_posedge(dut);
            dut.pad_clk_i = 1;
            dut.eval();
            uart0.step(dut.pad_uart0_txd_o);
            uart1.step(dut.pad_uart1_txd_o);
            uart2.step(dut.pad_uart2_txd_o);
        }
    }

    void cold_reset(uint8_t resethaltreq = 0, uint8_t rtc_sel = 0) {
        dut.pad_resethaltreq_i = resethaltreq;
        dut.pad_rtc_sel_i      = rtc_sel;
        dut.pad_rtc_clk_i      = 0;
        dut.pad_nmi_i          = 0;
        dut.pad_por_rst_n_i    = 0;
        dut.pad_sys_rst_n_i    = 0;
        dut.pad_jtag_trst_n_i  = 0;
        dut.pad_jtag_tck_i     = 0;
        dut.pad_jtag_tms_i     = 0;
        dut.pad_jtag_tdi_i     = 0;
        step_sys(16);
        dut.pad_jtag_trst_n_i  = 1;
        dut.pad_por_rst_n_i    = 1;
        dut.pad_sys_rst_n_i    = 1;
        step_sys(24);
        uart0.reset();
        uart1.reset();
        uart2.reset();
    }

    // One JTAG TCK cycle (synchronous with system clock running 4x faster than TCK)
    uint8_t jtag_tick(uint8_t tms, uint8_t tdi) {
        dut.pad_jtag_tms_i = tms & 1u;
        dut.pad_jtag_tdi_i = tdi & 1u;
        dut.pad_jtag_tck_i = 0;
        step_sys(2);
        // Sample TDO just before posedge TCK (updated on previous negedge TCK)
        uint8_t tdo = dut.pad_jtag_tdo_o & 1u;
        dut.pad_jtag_tck_i = 1;
        step_sys(2);
        dut.pad_jtag_tck_i = 0;
        step_sys(2);
        return tdo;
    }

    void jtag_reset_to_idle() {
        for (int i = 0; i < 6; ++i) jtag_tick(1, 0);
        jtag_tick(0, 0); // Run-Test/Idle
    }

    // Shift arbitrary-length bit vector (LSB first) in Shift-IR or Shift-DR and return to Run-Test/Idle
    std::vector<uint8_t> jtag_shift(bool is_ir, const std::vector<uint8_t>& bits_in, bool* saw_tdo_en = nullptr) {
        std::vector<uint8_t> bits_out(bits_in.size(), 0);
        jtag_tick(1, 0); // Select-DR
        if (is_ir) jtag_tick(1, 0); // Select-IR
        jtag_tick(0, 0); // Capture
        jtag_tick(0, 0); // Shift (enters Shift on posedge, TDO updates on negedge)
        for (size_t i = 0; i < bits_in.size(); ++i) {
            if (saw_tdo_en && dut.pad_jtag_tdo_en_o) *saw_tdo_en = true;
            uint8_t tms = (i + 1 == bits_in.size()) ? 1 : 0; // Exit1 on final bit
            bits_out[i] = jtag_tick(tms, bits_in[i]);
        }
        jtag_tick(1, 0); // Update
        jtag_tick(0, 0); // Run-Test/Idle
        return bits_out;
    }

    // Daisy-chain order: TDI -> A1 -> E1 -> E2 -> TDO (each IR = 5 bits)
    void jtag_set_irs(uint8_t ir_a1, uint8_t ir_e1, uint8_t ir_e2) {
        // First 5 bits shifted into TDI travel to E2, next 5 to E1, last 5 to A1
        std::vector<uint8_t> ir_bits(15, 0);
        for (int i = 0; i < 5; ++i) {
            ir_bits[i]      = (ir_e2 >> i) & 1u;
            ir_bits[5 + i]  = (ir_e1 >> i) & 1u;
            ir_bits[10 + i] = (ir_a1 >> i) & 1u;
        }
        jtag_shift(true, ir_bits);
    }

    // Target index: 0=A1, 1=E1, 2=E2
    void jtag_select_core_dmi(int core) {
        jtag_set_irs(
            core == 0 ? IR_DMI : IR_BYPASS,
            core == 1 ? IR_DMI : IR_BYPASS,
            core == 2 ? IR_DMI : IR_BYPASS
        );
    }

    // Perform 41-bit DMI scan on selected core (total 43-bit DR with 2 BYPASS TAPs)
    // Returns (resp_data, resp_op)
    std::pair<uint32_t, uint8_t> jtag_dmi_scan(int core, uint8_t addr, uint32_t data, uint8_t op) {
        // Trailing bypass bits after target (towards TDO): E2=0, E1=1, A1=2
        // Leading bypass bits before target (from TDI):   E2=2, E1=1, A1=0
        const int trail = (core == 2) ? 0 : (core == 1 ? 1 : 2);
        const uint64_t dmi41 =
            (static_cast<uint64_t>(addr & 0x7Fu) << 34) |
            (static_cast<uint64_t>(data) << 2) |
            static_cast<uint64_t>(op & 0x3u);
        std::vector<uint8_t> in_bits(43, 0);
        for (int i = 0; i < 41; ++i) {
            in_bits[trail + i] = static_cast<uint8_t>((dmi41 >> i) & 1ULL);
        }
        auto out_bits = jtag_shift(false, in_bits);
        uint64_t resp41 = 0;
        for (int i = 0; i < 41; ++i) {
            resp41 |= static_cast<uint64_t>(out_bits[trail + i] & 1u) << i;
        }
        uint32_t rdata = static_cast<uint32_t>((resp41 >> 2) & 0xFFFFFFFFULL);
        uint8_t rop = static_cast<uint8_t>(resp41 & 0x3ULL);
        return {rdata, rop};
    }

    void dmi_write(int core, uint8_t addr, uint32_t data) {
        jtag_select_core_dmi(core);
        jtag_dmi_scan(core, addr, data, 2u); // WRITE
        step_sys(48);
        jtag_dmi_scan(core, 0, 0, 0u); // NOP to flush/complete
        step_sys(16);
    }

    uint32_t dmi_read(int core, uint8_t addr) {
        jtag_select_core_dmi(core);
        jtag_dmi_scan(core, addr, 0, 1u); // READ
        step_sys(48);
        auto [val, op] = jtag_dmi_scan(core, 0, 0, 0u); // NOP captures response
        if (op != 0) {
            // Retry once if busy
            step_sys(64);
            auto [val2, op2] = jtag_dmi_scan(core, 0, 0, 0u);
            val = val2;
        }
        return val;
    }

    bool wait_halted(uint8_t expected, int max_cycles = 4000) {
        for (int c = 0; c < max_cycles; ++c) {
            if (dut.pad_halted_o == expected) return true;
            step_sys(1);
        }
        return false;
    }

    bool wait_all_icgs_gated(int max_cycles = 20000) {
        for (int c = 0; c < max_cycles; ++c) {
            step_sys(1);
            if (dut.pad_sleep_o == 7 &&
                icg_a1_en(&dut) == 0 &&
                icg_e1_en(&dut) == 0 &&
                icg_e2_en(&dut) == 0) {
                return true;
            }
        }
        return false;
    }
};

std::vector<uint32_t> build_spin_prog() {
    return { enc_jal(0, 0) };
}

// Program at +0x00 enters WFI (A1 enables Smrnmi NMIE first); NMI handler at +0x40 writes 'N' to UART THR.
std::vector<uint32_t> build_wfi_nmi_prog(bool is_a1) {
    std::vector<uint32_t> img(0x20, 0x00000013u); // NOP fill up to +0x80
    if (is_a1) {
        img[0] = enc_csrrsi(0, 0x744u, 8u); // mnstatus.NMIE = 1
        img[1] = INSN_WFI;
        img[2] = enc_jal(0, -4);
    } else {
        img[0] = INSN_WFI;
        img[1] = enc_jal(0, -4);
    }
    // Handler at byte offset 0x40 (word index 16)
    size_t h = 0x40 / 4;
    img[h + 0] = enc_lui(1, 0x10000u);      // x1 = 0x1000_0000 (UART THR)
    img[h + 1] = enc_addi(2, 0, 'N');       // x2 = 'N'
    img[h + 2] = enc_sw(1, 2, 0);           // THR = 'N'
    img[h + 3] = enc_jal(0, 0);             // spin
    return img;
}

// Program at +0x00 configures mtvec=+0x80, mtimecmp=3, enables MTIE+MIE, executes WFI.
// Handler at +0x80 clears mtimecmp=-1, writes 'T' to UART THR, and spins.
std::vector<uint32_t> build_wfi_timer_prog(bool is_a1) {
    std::vector<uint32_t> img(0x30, 0x00000013u);
    size_t p = 0;
    // x1 = PC + 0x80 -> mtvec (position-independent on both RV32 and RV64)
    img[p++] = enc_auipc(1, 0);
    img[p++] = enc_addi(1, 1, 0x80);
    img[p++] = enc_csrrw(0, 0x305u, 1);     // mtvec = handler
    // x2 = 0x0200_4000 (CLINT mtimecmp)
    img[p++] = enc_lui(2, 0x02004u);
    img[p++] = enc_addi(3, 0, 3);
    if (is_a1) {
        img[p++] = enc_sd(2, 3, 0);         // 64-bit mtimecmp = 3 on RV64 A1
    } else {
        img[p++] = enc_sw(2, 0, 4);         // mtimecmp_hi = 0
        img[p++] = enc_sw(2, 3, 0);         // mtimecmp_lo = 3
    }
    // Enable MTIE (bit 7), MIE (bit 3), and Smrnmi NMIE (mnstatus bit 3 on A1)
    if (is_a1) {
        img[p++] = enc_csrrsi(0, 0x744u, 8u); // mnstatus.NMIE = 1
    }
    img[p++] = enc_addi(4, 0, 0x80);
    img[p++] = enc_csrrs(0, 0x304u, 4);     // mie |= MTIE
    img[p++] = enc_csrrsi(0, 0x300u, 8u);   // mstatus |= MIE
    img[p++] = INSN_WFI;
    img[p++] = enc_jal(0, -4);

    // Timer handler at byte offset 0x80 (word index 32)
    size_t h = 0x80 / 4;
    img[h++] = enc_lui(2, 0x02004u);        // x2 = 0x0200_4000
    img[h++] = enc_addi(3, 0, -1);          // x3 = -1
    if (is_a1) {
        img[h++] = enc_sd(2, 3, 0);         // 64-bit mtimecmp = -1
    } else {
        img[h++] = enc_sw(2, 3, 0);         // mtimecmp_lo = -1
        img[h++] = enc_sw(2, 3, 4);         // mtimecmp_hi = -1
    }
    img[h++] = enc_lui(1, 0x10000u);        // x1 = 0x1000_0000 (UART THR)
    img[h++] = enc_addi(5, 0, 'T');         // x5 = 'T'
    img[h++] = enc_sw(1, 5, 0);             // THR = 'T'
    img[h++] = enc_jal(0, 0);               // spin
    return img;
}

} // namespace

int main(int argc, char** argv) {
    Verilated::commandArgs(argc, argv);
    MpwHarness h;

    // -----------------------------------------------------------------------
    // 1. Multi-Core IEEE 1149.1 JTAG Daisy-Chain: IDCODEs + 3-Core Halt
    // -----------------------------------------------------------------------
    auto spin = build_spin_prog();
    h.mem.load_ram_words(spin, 0);
    preload_e1_words(&h.dut, spin, 0);
    preload_e2_words(&h.dut, spin, 0);
    h.cold_reset(0, 0);

    h.jtag_reset_to_idle();
    bool saw_tdo_en = false;
    std::vector<uint8_t> zeros96(96, 0);
    auto id_bits = h.jtag_shift(false, zeros96, &saw_tdo_en);
    auto extract_u32 = [&](size_t bit_off) -> uint32_t {
        uint32_t v = 0;
        for (size_t i = 0; i < 32; ++i) v |= static_cast<uint32_t>(id_bits[bit_off + i] & 1u) << i;
        return v;
    };
    const uint32_t got_e2 = extract_u32(0);
    const uint32_t got_e1 = extract_u32(32);
    const uint32_t got_a1 = extract_u32(64);
    std::cout << std::hex << std::setfill('0')
              << "[mpw] JTAG daisy-chain IDCODEs: A1=0x" << std::setw(8) << got_a1
              << " E1=0x" << std::setw(8) << got_e1
              << " E2=0x" << std::setw(8) << got_e2 << std::dec << "\n";

    if (got_a1 != ID_A1 || got_e1 != ID_E1 || got_e2 != ID_E2) {
        std::cerr << "FAIL: JTAG IDCODE mismatch\n";
        return 1;
    }
    if (!saw_tdo_en || h.dut.pad_jtag_tdo_en_o != 0) {
        std::cerr << "FAIL: pad_jtag_tdo_en_o did not toggle cleanly during Shift-DR\n";
        return 2;
    }

    // Activate all 3 Debug Modules and halt all 3 cores via single 5-pin JTAG chain
    for (int core = 0; core < 3; ++core) {
        h.dmi_write(core, DMI_DMCONTROL, 0x00000001u); // dmactive=1
        h.dmi_write(core, DMI_DMCONTROL, 0x80000001u); // haltreq=1, dmactive=1
    }
    if (!h.wait_halted(7, 4000)) {
        std::cerr << "FAIL: expected pad_halted_o == 7 after JTAG halt, got "
                  << static_cast<int>(h.dut.pad_halted_o) << "\n";
        return 3;
    }
    for (int core = 0; core < 3; ++core) {
        uint32_t dmstatus = h.dmi_read(core, DMI_DMSTATUS);
        if ((dmstatus & (1u << 9)) == 0) {
            std::cerr << "FAIL: core " << core << " dmstatus.allhalted == 0 (0x"
                      << std::hex << dmstatus << std::dec << ")\n";
            return 4;
        }
    }
    std::cout << "[mpw] PASS Test 1: 3-core JTAG daisy-chain IDCODE + 3-core halt (pad_halted_o=3'b111)\n";

    // -----------------------------------------------------------------------
    // 2. Cold POR vs Warm Reset: pad_sys_rst_n_i=0 preserves all 3 DM sessions
    // -----------------------------------------------------------------------
    for (int core = 0; core < 3; ++core) {
        // Clear haltreq + ackhavereset, keep dmactive=1
        h.dmi_write(core, DMI_DMCONTROL, 0x10000001u);
        h.dmi_write(core, DMI_DMCONTROL, 0x40000001u); // resumereq=1
        h.dmi_write(core, DMI_DMCONTROL, 0x00000001u);
    }
    h.step_sys(64);

    // Pulse warm reset ONLY (pad_por_rst_n_i remains 1!)
    h.dut.pad_sys_rst_n_i = 0;
    h.step_sys(24);
    h.dut.pad_sys_rst_n_i = 1;
    h.step_sys(32);

    for (int core = 0; core < 3; ++core) {
        uint32_t dmctrl = h.dmi_read(core, DMI_DMCONTROL);
        uint32_t dmstat = h.dmi_read(core, DMI_DMSTATUS);
        if ((dmctrl & 1u) == 0) {
            std::cerr << "FAIL: core " << core << " lost dmactive across warm reset (dmcontrol=0x"
                      << std::hex << dmctrl << std::dec << ")\n";
            return 5;
        }
        if ((dmstat & (1u << 19)) == 0) {
            std::cerr << "FAIL: core " << core << " did not report allhavereset after warm reset (dmstatus=0x"
                      << std::hex << dmstat << std::dec << ")\n";
            return 6;
        }
    }
    // Contrast: cold POR resets all 3 DMs (dmactive returns to 0)
    h.cold_reset(0, 0);
    h.jtag_reset_to_idle();
    for (int core = 0; core < 3; ++core) {
        uint32_t dmctrl = h.dmi_read(core, DMI_DMCONTROL);
        if ((dmctrl & 1u) != 0) {
            std::cerr << "FAIL: core " << core << " kept dmactive=1 across cold POR\n";
            return 7;
        }
    }
    std::cout << "[mpw] PASS Test 2: Warm reset preserved all 3 JTAG DM sessions + set allhavereset; cold POR cleared DM\n";

    // -----------------------------------------------------------------------
    // 3. pad_resethaltreq_i Bring-Up Strap: halts all 3 cores at reset release
    // -----------------------------------------------------------------------
    h.cold_reset(/*resethaltreq=*/1, /*rtc_sel=*/0);
    if (!h.wait_halted(7, 2000)) {
        std::cerr << "FAIL: pad_resethaltreq_i=1 did not halt all 3 cores (pad_halted_o="
                  << static_cast<int>(h.dut.pad_halted_o) << ")\n";
        return 8;
    }
    // Verify via JTAG that A1/E1/E2 halted at reset vector (0x80000000 / 0x0 / 0x0)
    h.jtag_reset_to_idle();
    const uint32_t exp_pc[3] = { 0x80000000u, 0x00000000u, 0x00000000u };
    for (int core = 0; core < 3; ++core) {
        h.dmi_write(core, DMI_DMCONTROL, 0x00000001u); // dmactive=1
        h.dmi_write(core, DMI_COMMAND, 0x002207b1u);   // read CSR dpc (32-bit low)
        h.step_sys(64);
        uint32_t dpc = h.dmi_read(core, DMI_DATA0);
        if (dpc != exp_pc[core]) {
            std::cerr << "FAIL: core " << core << " resethalt dpc=0x" << std::hex << dpc
                      << " expected 0x" << exp_pc[core] << std::dec << "\n";
            return 9;
        }
    }
    std::cout << "[mpw] PASS Test 3: pad_resethaltreq_i=1 halted all 3 cores at reset vector (pad_halted_o=3'b111)\n";

    // -----------------------------------------------------------------------
    // 4a. Per-Core DitDahAsicIcg WFI Gating + pad_nmi_i Wakeup (all 3 cores)
    // -----------------------------------------------------------------------
    auto a1_nmi_prog = build_wfi_nmi_prog(true);
    auto mcu_nmi_prog = build_wfi_nmi_prog(false);
    h.mem.load_ram_words(a1_nmi_prog, 0);
    preload_e1_words(&h.dut, mcu_nmi_prog, 0);
    preload_e2_words(&h.dut, mcu_nmi_prog, 0);
    h.cold_reset(/*resethaltreq=*/0, /*rtc_sel=*/0);

    if (!h.wait_all_icgs_gated(20000)) {
        std::cerr << "FAIL: not all 3 ICGs gated in WFI (sleep=" << static_cast<int>(h.dut.pad_sleep_o)
                  << " icg_en=" << static_cast<int>(icg_a1_en(&h.dut))
                  << static_cast<int>(icg_e1_en(&h.dut))
                  << static_cast<int>(icg_e2_en(&h.dut)) << ")\n";
        return 10;
    }
    // Pulse pad_nmi_i while all 3 per-core ICGs are gated OFF
    h.dut.pad_nmi_i = 1;
    h.step_sys(12);
    h.dut.pad_nmi_i = 0;

    bool nmi_ok = false;
    for (int cyc = 0; cyc < 30000; ++cyc) {
        h.step_sys(1);
        if (h.uart0.captured.find('N') != std::string::npos &&
            h.uart1.captured.find('N') != std::string::npos &&
            h.uart2.captured.find('N') != std::string::npos) {
            nmi_ok = true;
            break;
        }
    }
    if (!nmi_ok) {
        std::cerr << "FAIL: NMI wakeup from clock-gated WFI missing UART 'N' (u0='"
                  << h.uart0.captured << "' u1='" << h.uart1.captured
                  << "' u2='" << h.uart2.captured << "')\n";
        return 11;
    }
    std::cout << "[mpw] PASS Test 4a: All 3 ICGs gated in WFI and woke cleanly on pad_nmi_i (UART0/1/2='N')\n";

    // -----------------------------------------------------------------------
    // 4b. Per-Core DitDahAsicIcg WFI Gating + JTAG Wakeup (zero deadlock)
    // -----------------------------------------------------------------------
    h.cold_reset(/*resethaltreq=*/0, /*rtc_sel=*/0);
    if (!h.wait_all_icgs_gated(20000)) {
        std::cerr << "FAIL: not all 3 ICGs gated before JTAG wake check\n";
        return 12;
    }
    h.jtag_reset_to_idle();
    for (int core = 0; core < 3; ++core) {
        h.dmi_write(core, DMI_DMCONTROL, 0x00000001u);
        h.dmi_write(core, DMI_DMCONTROL, 0x80000001u);
    }
    if (!h.wait_halted(7, 8000)) {
        std::cerr << "FAIL: JTAG halt failed to wake clock-gated cores (pad_halted_o="
                  << static_cast<int>(h.dut.pad_halted_o) << ")\n";
        return 13;
    }
    std::cout << "[mpw] PASS Test 4b: All 3 ICGs gated in WFI and woke cleanly on JTAG halt (pad_halted_o=3'b111)\n";

    // -----------------------------------------------------------------------
    // 4c. Per-Core DitDahAsicIcg WFI Gating + RTC-selected CLINT Timer IRQ Wakeup
    // -----------------------------------------------------------------------
    auto a1_tmr_prog = build_wfi_timer_prog(true);
    auto mcu_tmr_prog = build_wfi_timer_prog(false);
    h.mem.load_ram_words(a1_tmr_prog, 0);
    preload_e1_words(&h.dut, mcu_tmr_prog, 0);
    preload_e2_words(&h.dut, mcu_tmr_prog, 0);
    h.cold_reset(/*resethaltreq=*/0, /*rtc_sel=*/1);

    if (!h.wait_all_icgs_gated(20000)) {
        std::cerr << "FAIL: not all 3 ICGs gated in timer-WFI with rtc_sel=1\n";
        return 14;
    }
    // Pulse pad_rtc_clk_i 8 times while all 3 core clocks are gated OFF
    for (int edge = 0; edge < 8; ++edge) {
        h.dut.pad_rtc_clk_i = 1;
        h.step_sys(10);
        h.dut.pad_rtc_clk_i = 0;
        h.step_sys(10);
    }
    bool tmr_ok = false;
    for (int cyc = 0; cyc < 30000; ++cyc) {
        h.step_sys(1);
        if (h.uart0.captured.find('T') != std::string::npos &&
            h.uart1.captured.find('T') != std::string::npos &&
            h.uart2.captured.find('T') != std::string::npos) {
            tmr_ok = true;
            break;
        }
    }
    if (!tmr_ok) {
        std::cerr << "FAIL: RTC timer IRQ wakeup from clock-gated WFI missing UART 'T' (u0='"
                  << h.uart0.captured << "' u1='" << h.uart1.captured
                  << "' u2='" << h.uart2.captured << "')\n";
        return 15;
    }
    if (h.dut.pad_err_o != 0) {
        std::cerr << "FAIL: unexpected pad_err_o=" << static_cast<int>(h.dut.pad_err_o) << "\n";
        return 16;
    }
    std::cout << "[mpw] PASS Test 4c: All 3 ICGs gated in WFI and woke cleanly on RTC timer IRQ (UART0/1/2='T')\n";
    std::cout << "PASS ALL MPW INTEGRATION TESTS\n";
    return 0;
}
"""


class TestMpwTopIntegration(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        if not (MPW_RTL_DIR / "filelist.f").is_file():
            raise unittest.SkipTest(
                f"Missing {MPW_RTL_DIR / 'filelist.f'}; elaborate mpw_a1_e1_e2 first."
            )
        cls.verilator = shutil.which("verilator")
        if not cls.verilator:
            raise unittest.SkipTest("verilator not installed")

    def test_mpw_sram_wrappers_and_dft_manifest(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            inv_path = root / "sram_inventory.json"
            wrap_dir = root / "wrappers"
            dft_path = root / "dft/dft_memories.json"
            subprocess.run(
                [
                    sys.executable,
                    str(SRAM_REPL_SCRIPT),
                    "--input",
                    str(MPW_RTL_DIR),
                    "--inventory",
                    str(inv_path),
                    "--emit-wrappers",
                    str(wrap_dir),
                    "--dft-manifest",
                    str(dft_path),
                ],
                check=True,
                capture_output=True,
                text=True,
            )
            inv = json.loads(inv_path.read_text(encoding="utf-8"))
            self.assertGreaterEqual(inv["memoryCount"], 8)
            dft_fl = (dft_path.parent / "sram_dft.f").read_text(encoding="utf-8")
            self.assertIn("${SRAM_LIB_DIR}/", dft_fl)
            for mem in inv["memories"]:
                wrapper_sv = wrap_dir / f"{mem['module']}_asic_wrapper.sv"
                self.assertTrue(wrapper_sv.is_file())
                subprocess.run(
                    [
                        self.verilator,
                        "--lint-only",
                        "-Wall",
                        "-Wno-DECLFILENAME",
                        "--top-module",
                        mem["module"],
                        str(wrapper_sv),
                    ],
                    check=True,
                    capture_output=True,
                    text=True,
                )

    def test_mpw_verilator_jtag_reset_strap_icg_wakeup(self) -> None:
        sv_files = read_mpw_filelist(MPW_RTL_DIR)
        self.assertTrue(
            any(p.name == "DitDahA1ClockMux.sv" for p in sv_files),
            "DitDahA1ClockMux.sv must be staged in MPW filelist.f",
        )
        out_dir = REPO_ROOT / "build/sim_verilator/mpw_top_test"
        out_dir.mkdir(parents=True, exist_ok=True)
        tb_cpp = out_dir / "tb_mpw_top.cpp"
        tb_cpp.write_text(MPW_INTEGRATION_TB_CPP, encoding="utf-8")

        common_flags = [
            "--cc",
            "--public-flat-rw",
            "-O2",
            "-Wno-fatal",
            "-Wno-DECLFILENAME",
            "-Wno-WIDTHEXPAND",
            "-Wno-WIDTHTRUNC",
            "-Wno-UNUSEDSIGNAL",
            "-Wno-UNUSEDPARAM",
            "-Wno-PINCONNECTEMPTY",
            "-Wno-SYNCASYNCNET",
            "-Wno-CASEINCOMPLETE",
            "--top-module",
            "DitDahMpWTopTemplate",
            "--Mdir",
            str(out_dir),
            str(PRIMITIVES_SV),
            *[str(p) for p in sv_files],
            str(MPW_TOP_SV),
        ]
        subprocess.run([self.verilator, *common_flags], check=True)
        generate_mpw_introspection_header(
            out_dir / "VDitDahMpWTopTemplate___024root.h",
            out_dir / "mpw_introspect.h",
        )
        subprocess.run(
            [
                self.verilator,
                "--exe",
                "--build",
                "-j",
                "4",
                "-CFLAGS",
                f"-O2 -I{out_dir}",
                *common_flags,
                str(tb_cpp),
            ],
            check=True,
        )
        exe = out_dir / "VDitDahMpWTopTemplate"
        res = subprocess.run([str(exe)], check=True, capture_output=True, text=True)
        print(res.stdout, end="")
        self.assertIn("PASS ALL MPW INTEGRATION TESTS", res.stdout)


if __name__ == "__main__":
    unittest.main()
