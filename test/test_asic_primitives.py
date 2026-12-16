#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Verilator simulation tests for DitDahAsicRtcTickSync and DitDahMpWTopTemplate strap/clock behavior."""

from __future__ import annotations

from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

REPO_ROOT = Path(__file__).resolve().parent.parent
PRIMITIVES_SV = REPO_ROOT / "tech/asic_generic/primitives/DitDahAsicPrimitives.sv"
MPW_TOP_SV = REPO_ROOT / "targets/asic_mpw_template/rtl/DitDahMpWTopTemplate.sv"

RTC_SYNC_TB_CPP = r"""
#include <cstdint>
#include <iostream>
#include "VDitDahAsicRtcTickSync.h"
#include "verilated.h"

int main(int argc, char** argv) {
    Verilated::commandArgs(argc, argv);
    VDitDahAsicRtcTickSync dut;

    dut.sys_clk_i   = 0;
    dut.sys_rst_n_i = 0;
    dut.rtc_clk_i   = 0;
    dut.rtc_rst_n_i = 0;
    dut.test_mode_i = 0;
    dut.eval();

    auto step_sys = [&]() {
        dut.sys_clk_i = 0;
        dut.eval();
        dut.sys_clk_i = 1;
        dut.eval();
    };

    // Hold both resets low: tick_o must remain 0
    for (int i = 0; i < 8; ++i) {
        if ((i % 3) == 0) dut.rtc_clk_i ^= 1;
        step_sys();
        if (dut.tick_o != 0) {
            std::cerr << "FAIL: tick_o asserted during reset\n";
            return 1;
        }
    }

    // Release resets together
    dut.sys_rst_n_i = 1;
    dut.rtc_rst_n_i = 1;
    dut.rtc_clk_i   = 0;
    dut.eval();

    // Drive async rtc_clk with asymmetric duty cycle (5 sys cycles high, 18 low)
    // First 2 rising edges release u_rtc_rst_sync; 3rd edge sets rtc_toggle_q = 1 (odd count -> ends at 1).
    const int kFirstBatchEdges = 21; // 2 reset sync + 19 toggles -> rtc_toggle_q == 1
    int rtc_rising_edges = 0;
    int tick_pulses = 0;
    int prev_tick = 0;
    int phase = 0;
    const int kPeriod = 23;
    const int kHigh = 5;

    for (int cyc = 0; cyc < 520; ++cyc) {
        uint8_t next_rtc = (rtc_rising_edges < kFirstBatchEdges && phase >= 1 && phase < (1 + kHigh)) ? 1 : 0;
        if (next_rtc && !dut.rtc_clk_i) {
            ++rtc_rising_edges;
        }
        dut.rtc_clk_i = next_rtc;
        phase = (phase + 1) % kPeriod;

        step_sys();

        if (dut.tick_o) {
            if (prev_tick) {
                std::cerr << "FAIL: tick_o stayed high for >1 sys_clk cycle at cyc=" << cyc << "\n";
                return 2;
            }
            ++tick_pulses;
        }
        prev_tick = dut.tick_o;
    }

    const int expected_first = kFirstBatchEdges - 2;
    if (tick_pulses != expected_first) {
        std::cerr << "FAIL: expected " << expected_first << " pulses, observed " << tick_pulses << "\n";
        return 3;
    }

    // Mid-run independent warm sys_rst_n_i pulse while rtc_toggle_q == 1 and rtc_clk_i is idle:
    // Must NOT emit a spurious tick_o pulse upon warm reset release!
    dut.rtc_clk_i   = 0;
    dut.sys_rst_n_i = 0;
    for (int cyc = 0; cyc < 4; ++cyc) {
        step_sys();
        if (dut.tick_o != 0) {
            std::cerr << "FAIL: tick_o asserted during warm sys_rst_n_i\n";
            return 4;
        }
    }
    dut.sys_rst_n_i = 1;
    for (int cyc = 0; cyc < 16; ++cyc) {
        step_sys();
        if (dut.tick_o != 0) {
            std::cerr << "FAIL: spurious tick_o on warm sys_rst_n_i release while rtc_toggle_q == 1 (cyc=" << cyc << ")\n";
            return 5;
        }
    }

    // Next single rtc_clk edge after warm reset must produce exactly 1 clean pulse
    int post_warm_pulses = 0;
    for (int cyc = 0; cyc < 20; ++cyc) {
        dut.rtc_clk_i = (cyc >= 2 && cyc < 7) ? 1 : 0;
        step_sys();
        if (dut.tick_o) ++post_warm_pulses;
    }
    if (post_warm_pulses != 1) {
        std::cerr << "FAIL: expected 1 pulse after warm reset, observed " << post_warm_pulses << "\n";
        return 6;
    }

    // Verify test_mode_i bypass: even with rtc_clk_i stuck at 0, sys_clk_i clocks rtc_toggle_q cleanly.
    dut.test_mode_i = 1;
    dut.rtc_clk_i   = 0;
    dut.rtc_rst_n_i = 0;
    dut.sys_rst_n_i = 0;
    step_sys();
    dut.rtc_rst_n_i = 1;
    dut.sys_rst_n_i = 1;

    int test_mode_pulses = 0;
    for (int cyc = 0; cyc < 16; ++cyc) {
        step_sys();
        if (dut.tick_o) ++test_mode_pulses;
    }
    if (test_mode_pulses == 0) {
        std::cerr << "FAIL: test_mode_i bypass did not clock rtc_toggle_q from sys_clk_i\n";
        return 7;
    }

    std::cout << "PASS DitDahAsicRtcTickSync (async_pulses=" << tick_pulses
              << ", post_warm_pulses=" << post_warm_pulses
              << ", test_mode_pulses=" << test_mode_pulses << ")\n";
    return 0;
}
"""

MPW_SLEEP_STUB_SV = """\
module DitDahSocHeteroA1E1E2 (
    input  logic        a1Clock_clock,
    input  logic        a1Jtag_tck,
    input  logic        a1Jtag_trstN,
    input  logic        a1Jtag_tms,
    input  logic        a1Jtag_tdi,
    output logic        a1Jtag_tdo,
    output logic        a1Jtag_tdoEnable,
    input  logic        a1Power_qreqn,
    output logic        a1Power_qacceptn,
    output logic        a1Power_qdeny,
    output logic        a1Power_qactive,
    output logic        a1Power_clockGateEn,
    output logic        a1Status_trap,
    output logic        a1Status_busy,
    output logic        a1Status_sleep,
    output logic        a1Status_halted,
    output logic        a1Status_err,
    input  logic        bringup_bootSel,
    input  logic        bringup_rtcSel,
    input  logic        bringup_resethaltreq,
    input  logic        bringup_nmi,
    input  logic        clock_clock,
    input  logic        dft_testMode,
    input  logic        dft_scanEnable,
    input  logic        dft_clockBypass,
    input  logic        e1Clock_clock,
    input  logic        e1Jtag_tck,
    input  logic        e1Jtag_trstN,
    input  logic        e1Jtag_tms,
    input  logic        e1Jtag_tdi,
    output logic        e1Jtag_tdo,
    output logic        e1Jtag_tdoEnable,
    output logic        e1Status_trap,
    output logic        e1Status_busy,
    output logic        e1Status_sleep,
    output logic        e1Status_irqPending,
    output logic        e1Status_halted,
    output logic        e1Status_err,
    output logic        e1Status_debugWake,
    input  logic        e2Clock_clock,
    input  logic        e2Jtag_tck,
    input  logic        e2Jtag_trstN,
    input  logic        e2Jtag_tms,
    input  logic        e2Jtag_tdi,
    output logic        e2Jtag_tdo,
    output logic        e2Jtag_tdoEnable,
    output logic        e2Status_trap,
    output logic        e2Status_busy,
    output logic        e2Status_sleep,
    output logic        e2Status_halted,
    output logic        e2Status_err,
    output logic        e2Status_debugWake,
    input  logic        mem_aw_ready,
    output logic        mem_aw_valid,
    output logic [1:0]  mem_aw_bits_id,
    output logic [33:0] mem_aw_bits_addr,
    output logic [7:0]  mem_aw_bits_len,
    output logic [2:0]  mem_aw_bits_size,
    output logic [1:0]  mem_aw_bits_burst,
    output logic        mem_aw_bits_lock,
    output logic [3:0]  mem_aw_bits_cache,
    output logic [2:0]  mem_aw_bits_prot,
    output logic [3:0]  mem_aw_bits_qos,
    output logic [3:0]  mem_aw_bits_region,
    input  logic        mem_w_ready,
    output logic        mem_w_valid,
    output logic [63:0] mem_w_bits_data,
    output logic [7:0]  mem_w_bits_strb,
    output logic        mem_w_bits_last,
    output logic        mem_b_ready,
    input  logic        mem_b_valid,
    input  logic [1:0]  mem_b_bits_id,
    input  logic [1:0]  mem_b_bits_resp,
    input  logic        mem_ar_ready,
    output logic        mem_ar_valid,
    output logic [1:0]  mem_ar_bits_id,
    output logic [33:0] mem_ar_bits_addr,
    output logic [7:0]  mem_ar_bits_len,
    output logic [2:0]  mem_ar_bits_size,
    output logic [1:0]  mem_ar_bits_burst,
    output logic        mem_ar_bits_lock,
    output logic [3:0]  mem_ar_bits_cache,
    output logic [2:0]  mem_ar_bits_prot,
    output logic [3:0]  mem_ar_bits_qos,
    output logic [3:0]  mem_ar_bits_region,
    output logic        mem_r_ready,
    input  logic        mem_r_valid,
    input  logic [1:0]  mem_r_bits_id,
    input  logic [63:0] mem_r_bits_data,
    input  logic [1:0]  mem_r_bits_resp,
    input  logic        mem_r_bits_last,
    input  logic        reset_reset,
    input  logic        rtcTick_tick,
    output logic        uart0_tx,
    input  logic        uart0_rx,
    output logic        uart1_tx,
    input  logic        uart1_rx,
    output logic        uart2_tx,
    input  logic        uart2_rx,
    input  logic        warmReset_reset
);
    logic [7:0] aon_clk_count_q;
    logic [7:0] a1_clk_count_q;
    logic [7:0] e1_clk_count_q;
    logic [7:0] e2_clk_count_q;
    logic       a1_stopped_q;

    always_ff @(posedge clock_clock) begin
        if (reset_reset) begin
            aon_clk_count_q <= 8'h00;
            a1_stopped_q    <= 1'b0;
        end else begin
            aon_clk_count_q <= aon_clk_count_q + 8'h01;
            a1_stopped_q    <= !a1Power_qreqn;
        end
    end
    always_ff @(posedge a1Clock_clock) begin
        if (reset_reset || warmReset_reset) a1_clk_count_q <= 8'h00;
        else                                a1_clk_count_q <= a1_clk_count_q + 8'h01;
    end
    always_ff @(posedge e1Clock_clock) begin
        if (reset_reset || warmReset_reset) e1_clk_count_q <= 8'h00;
        else                                e1_clk_count_q <= e1_clk_count_q + 8'h01;
    end
    always_ff @(posedge e2Clock_clock) begin
        if (reset_reset || warmReset_reset) e2_clk_count_q <= 8'h00;
        else                                e2_clk_count_q <= e2_clk_count_q + 8'h01;
    end

    assign a1Power_qacceptn    = !a1_stopped_q;
    assign a1Power_qdeny       = 1'b0;
    assign a1Power_qactive     = bringup_nmi;
    assign a1Power_clockGateEn = a1_stopped_q && !dft_clockBypass && !dft_testMode;
    assign a1Status_trap       = aon_clk_count_q[0];
    assign a1Status_busy       = 1'b0;
    assign a1Status_sleep      = 1'b1;
    assign a1Status_halted     = bringup_resethaltreq;
    assign a1Status_err        = 1'b0;
    assign a1Jtag_tdo          = a1Jtag_tdi;
    assign a1Jtag_tdoEnable    = 1'b0;
    assign e1Jtag_tdo          = e1Jtag_tdi;
    assign e1Jtag_tdoEnable    = 1'b0;
    assign e2Jtag_tdo          = e2Jtag_tdi;
    assign e2Jtag_tdoEnable    = 1'b0;
    assign e1Status_trap       = 1'b0;
    assign e1Status_busy       = 1'b0;
    assign e1Status_sleep      = 1'b1;
    assign e1Status_irqPending = 1'b0;
    assign e1Status_halted     = bringup_resethaltreq;
    assign e1Status_err        = 1'b0;
    assign e1Status_debugWake  = bringup_nmi;
    assign e2Status_trap       = 1'b0;
    assign e2Status_busy       = 1'b0;
    assign e2Status_sleep      = 1'b1;
    assign e2Status_halted     = bringup_resethaltreq;
    assign e2Status_err        = 1'b0;
    assign e2Status_debugWake  = bringup_nmi;
    assign mem_aw_valid        = 1'b0;
    assign mem_aw_bits_id      = '0;
    assign mem_aw_bits_addr    = '0;
    assign mem_aw_bits_len     = '0;
    assign mem_aw_bits_size    = '0;
    assign mem_aw_bits_burst   = '0;
    assign mem_aw_bits_lock    = 1'b0;
    assign mem_aw_bits_cache   = '0;
    assign mem_aw_bits_prot    = '0;
    assign mem_aw_bits_qos     = '0;
    assign mem_aw_bits_region  = '0;
    assign mem_w_valid         = 1'b0;
    assign mem_w_bits_data     = '0;
    assign mem_w_bits_strb     = '0;
    assign mem_w_bits_last     = 1'b0;
    assign mem_b_ready         = 1'b1;
    assign mem_ar_valid        = 1'b0;
    assign mem_ar_bits_id      = '0;
    assign mem_ar_bits_addr    = '0;
    assign mem_ar_bits_len     = '0;
    assign mem_ar_bits_size    = '0;
    assign mem_ar_bits_burst   = '0;
    assign mem_ar_bits_lock    = 1'b0;
    assign mem_ar_bits_cache   = '0;
    assign mem_ar_bits_prot    = '0;
    assign mem_ar_bits_qos     = '0;
    assign mem_ar_bits_region  = '0;
    assign mem_r_ready         = 1'b1;
    assign uart0_tx            = 1'b1;
    assign uart1_tx            = 1'b1;
    assign uart2_tx            = 1'b1;
endmodule
"""

MPW_TB_CPP = r"""
#include <cstdint>
#include <iostream>
#include "VDitDahMpWTopTemplate.h"
#include "VDitDahMpWTopTemplate___024root.h"
#include "verilated.h"

int main(int argc, char** argv) {
    Verilated::commandArgs(argc, argv);
    VDitDahMpWTopTemplate dut;

    dut.pad_clk_i          = 0;
    dut.pad_por_rst_n_i    = 0;
    dut.pad_sys_rst_n_i    = 0;
    dut.pad_rtc_clk_i      = 0;
    dut.pad_rtc_sel_i      = 0;
    dut.pad_test_mode_i    = 0;
    dut.pad_scan_en_i      = 0;
    dut.pad_cg_bypass_i    = 0;
    dut.pad_boot_sel_i     = 1; // Assert boot strap high across cold POR release
    dut.pad_resethaltreq_i = 0;
    dut.pad_nmi_i          = 0;
    dut.pad_uart0_rxd_i    = 1;
    dut.pad_uart1_rxd_i    = 1;
    dut.pad_uart2_rxd_i    = 1;
    dut.pad_jtag_tck_i     = 0;
    dut.pad_jtag_trst_n_i  = 1;
    dut.pad_jtag_tms_i     = 0;
    dut.pad_jtag_tdi_i     = 0;
    dut.eval();

    auto step = [&]() {
        dut.pad_clk_i = 0;
        dut.eval();
        dut.pad_clk_i = 1;
        dut.eval();
    };

    for (int i = 0; i < 4; ++i) step();
    dut.pad_por_rst_n_i = 1;
    dut.pad_sys_rst_n_i = 1;
    for (int i = 0; i < 10; ++i) step();

    // Flip pad_boot_sel_i low after POR capture window; boot_sel_q must remain latched at 1.
    dut.pad_boot_sel_i = 0;
    for (int i = 0; i < 8; ++i) step();

    const uint8_t latched_boot_sel = dut.rootp->DitDahMpWTopTemplate__DOT__boot_sel_q;
    if (latched_boot_sel != 1) {
        std::cerr << "FAIL: boot_sel_q failed to latch pad_boot_sel_i=1 across POR (got "
                  << static_cast<int>(latched_boot_sel) << ")\n";
        return 1;
    }

    // All 3 cores report sleep=1 (pad_sleep_o == 7) with cg_bypass=0:
    // Always-on clock must keep running while all 3 per-core ICGs gate cleanly.
    if (dut.pad_sleep_o != 7) {
        std::cerr << "FAIL: expected pad_sleep_o == 7, got " << static_cast<int>(dut.pad_sleep_o) << "\n";
        return 2;
    }
    const uint8_t aon0 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__aon_clk_count_q;
    const uint8_t a1_0 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__a1_clk_count_q;
    const uint8_t e1_0 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__e1_clk_count_q;
    const uint8_t e2_0 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__e2_clk_count_q;
    for (int i = 0; i < 8; ++i) step();
    const uint8_t aon1 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__aon_clk_count_q;
    const uint8_t a1_1 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__a1_clk_count_q;
    const uint8_t e1_1 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__e1_clk_count_q;
    const uint8_t e2_1 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__e2_clk_count_q;
    if (static_cast<uint8_t>(aon1 - aon0) != 8) {
        std::cerr << "FAIL: always-on clock stalled while all_sleep==1\n";
        return 3;
    }
    if (a1_1 != a1_0 || e1_1 != e1_0 || e2_1 != e2_0) {
        std::cerr << "FAIL: per-core ICG did not gate during WFI sleep\n";
        return 4;
    }

    // Assert pad_nmi_i -> wakes all 3 per-core ICGs cleanly.
    dut.pad_nmi_i = 1;
    for (int i = 0; i < 12; ++i) step();
    const uint8_t a1_2 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__a1_clk_count_q;
    const uint8_t e1_2 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__e1_clk_count_q;
    const uint8_t e2_2 = dut.rootp->DitDahMpWTopTemplate__DOT__u_soc__DOT__e2_clk_count_q;
    if (a1_2 == a1_1 || e1_2 == e1_1 || e2_2 == e2_1) {
        std::cerr << "FAIL: per-core ICG failed to wake on pad_nmi_i\n";
        return 5;
    }

    std::cout << "PASS DitDahMpWTopTemplate (boot_sel_q=1, aon_delta=8, icg_gated_and_woken=1)\n";
    return 0;
}
"""


class TestAsicPrimitivesSim(unittest.TestCase):
    def test_rtc_tick_sync_simulation(self) -> None:
        verilator = shutil.which("verilator")
        self.assertIsNotNone(verilator, "verilator must be installed")
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            tb_cpp = work / "tb_rtc_sync.cpp"
            tb_cpp.write_text(RTC_SYNC_TB_CPP, encoding="utf-8")
            mdir = work / "obj"
            subprocess.run(
                [
                    verilator,
                    "--cc",
                    "--exe",
                    "--build",
                    "-Wall",
                    "-Wno-DECLFILENAME",
                    "-Wno-MULTITOP",
                    "--top-module",
                    "DitDahAsicRtcTickSync",
                    "--Mdir",
                    str(mdir),
                    str(PRIMITIVES_SV),
                    str(tb_cpp),
                ],
                check=True,
                capture_output=True,
                text=True,
            )
            exe = mdir / "VDitDahAsicRtcTickSync"
            res = subprocess.run([str(exe)], check=True, capture_output=True, text=True)
            self.assertIn("PASS DitDahAsicRtcTickSync", res.stdout)

    def test_mpw_top_boot_sel_and_wfi_clock_alive(self) -> None:
        verilator = shutil.which("verilator")
        self.assertIsNotNone(verilator, "verilator must be installed")
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            stub_sv = work / "DitDahSocHeteroA1E1E2.sv"
            stub_sv.write_text(MPW_SLEEP_STUB_SV, encoding="utf-8")
            tb_cpp = work / "tb_mpw.cpp"
            tb_cpp.write_text(MPW_TB_CPP, encoding="utf-8")
            mdir = work / "obj"
            subprocess.run(
                [
                    verilator,
                    "--cc",
                    "--exe",
                    "--build",
                    "--public-flat-rw",
                    "-Wall",
                    "-Wno-DECLFILENAME",
                    "-Wno-UNUSEDSIGNAL",
                    "--top-module",
                    "DitDahMpWTopTemplate",
                    "--Mdir",
                    str(mdir),
                    str(PRIMITIVES_SV),
                    str(stub_sv),
                    str(MPW_TOP_SV),
                    str(tb_cpp),
                ],
                check=True,
                capture_output=True,
                text=True,
            )
            exe = mdir / "VDitDahMpWTopTemplate"
            res = subprocess.run([str(exe)], check=True, capture_output=True, text=True)
            self.assertIn("PASS DitDahMpWTopTemplate", res.stdout)


if __name__ == "__main__":
    unittest.main()
