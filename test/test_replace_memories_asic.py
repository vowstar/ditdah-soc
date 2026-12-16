#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Unit tests for replace_memories_asic.py and Verilator lint checks on ASIC templates."""

from __future__ import annotations

import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT = REPO_ROOT / "tech/asic_generic/mem_replace/replace_memories_asic.py"
PRIMITIVES_SV = REPO_ROOT / "tech/asic_generic/primitives/DitDahAsicPrimitives.sv"
MPW_TOP_SV = REPO_ROOT / "targets/asic_mpw_template/rtl/DitDahMpWTopTemplate.sv"
GENERIC_SDC = REPO_ROOT / "tech/asic_generic/constraints/generic.sdc"

SAMPLE_SDP_SV = """\
// Generated test fixture
module sample_sdp_256x64(
  input  [7:0]  R0_addr,
  input         R0_en,
                R0_clk,
  output [63:0] R0_data,
  input  [7:0]  W0_addr,
  input         W0_en,
                W0_clk,
  input  [63:0] W0_data,
  input  [7:0]  W0_mask
);
  reg [63:0] Memory[0:255];
  reg        _R0_en_d0;
  reg [7:0]  _R0_addr_d0;
  always @(posedge R0_clk) begin
    _R0_en_d0 <= R0_en;
    _R0_addr_d0 <= R0_addr;
  end
  always @(posedge W0_clk) begin
    if (W0_en) begin
      for (integer i = 0; i < 8; i = i + 1)
        if (W0_mask[i]) Memory[W0_addr][i*8 +: 8] <= W0_data[i*8 +: 8];
    end
  end
  assign R0_data = _R0_en_d0 ? Memory[_R0_addr_d0] : 64'bx;
endmodule
"""

SAMPLE_SDP_SCALAR_MASK_SV = """\
module sample_sdp_scalar_mask_64x16(
  input  [5:0]  R0_addr,
  input         R0_en,
                R0_clk,
  output [15:0] R0_data,
  input  [5:0]  W0_addr,
  input         W0_en,
                W0_clk,
  input  [15:0] W0_data,
  input         W0_mask
);
  reg [15:0] Memory[0:63];
  reg        _R0_en_d0;
  reg [5:0]  _R0_addr_d0;
  always @(posedge R0_clk) begin
    _R0_en_d0 <= R0_en;
    _R0_addr_d0 <= R0_addr;
  end
  always @(posedge W0_clk) begin
    if (W0_en && W0_mask) Memory[W0_addr] <= W0_data;
  end
  assign R0_data = _R0_en_d0 ? Memory[_R0_addr_d0] : 16'bx;
endmodule
"""

SAMPLE_BAD_MASK_SV = """\
module sample_bad_mask_64x30(
  input  [5:0]  R0_addr,
  input         R0_en,
                R0_clk,
  output [29:0] R0_data,
  input  [5:0]  W0_addr,
  input         W0_en,
                W0_clk,
  input  [29:0] W0_data,
  input  [3:0]  W0_mask
);
  reg [29:0] Memory[0:63];
  assign R0_data = Memory[R0_addr];
endmodule
"""

SAMPLE_SP_SV = """\
module sample_sp_128x32(
  input  [6:0]  RW0_addr,
  input         RW0_en,
                RW0_clk,
                RW0_wmode,
  input  [31:0] RW0_wdata,
  output [31:0] RW0_rdata
);
  reg [31:0] Memory[0:127];
  reg [31:0] rdata_q;
  always @(posedge RW0_clk) begin
    if (RW0_en && RW0_wmode) Memory[RW0_addr] <= RW0_wdata;
    else if (RW0_en)         rdata_q <= Memory[RW0_addr];
  end
  assign RW0_rdata = rdata_q;
endmodule
"""

SAMPLE_E2_SRAM_SV = """\
module DitDahE2Sram #(
  parameter DEPTH = 1024,
  parameter WIDTH = 32,
  parameter MASK_GRANULARITY = 8,
  parameter READ_LATENCY = 1,
  parameter ADDRESS_WIDTH = DEPTH > 1 ? $clog2(DEPTH) : 1
) (
  input wire clock,
  input wire [ADDRESS_WIDTH-1:0] address,
  input wire readEnable,
  input wire [WIDTH/MASK_GRANULARITY-1:0] writeMask,
  input wire [WIDTH-1:0] writeData,
  output reg [WIDTH-1:0] readData
);
  reg [WIDTH-1:0] memory [0:DEPTH-1];
  always @(posedge clock) begin
    if (readEnable) readData <= memory[address];
  end
endmodule
"""

SAMPLE_NON_MEM_SV = """\
module plain_logic(input logic a, output logic y);
  assign y = ~a;
endmodule
"""

MOCK_MACROS_SV = """\
module CUSTOM_SDP_256X64 (
    input  logic        CLKB,
    input  logic        CENB,
    input  logic [7:0]  AB,
    output logic [63:0] QB,
    input  logic        CLKA,
    input  logic        CENA,
    input  logic [7:0]  AA,
    input  logic [63:0] DA,
    input  logic [7:0]  BWENA,
    input  logic [2:0]  MARGIN_TRIM,
    input  logic        SLEEP_N
);
    assign QB = {64{CLKB ^ CENB ^ (^AB) ^ CLKA ^ CENA ^ (^AA) ^ (^DA) ^ (^BWENA) ^ (^MARGIN_TRIM) ^ SLEEP_N}};
endmodule

module DITDAH_SRAM_SP_128X32 (
    input  logic [6:0]  RW0_addr,
    input  logic        RW0_en,
    input  logic        RW0_clk,
    input  logic        RW0_wmode,
    input  logic [31:0] RW0_wdata,
    output logic [31:0] RW0_rdata
);
    assign RW0_rdata = {32{(^RW0_addr) ^ RW0_en ^ RW0_clk ^ RW0_wmode ^ (^RW0_wdata)}};
endmodule

module DITDAH_SRAM_SP_MASKED_1024X32 (
    input  logic        CLK,
    input  logic        CEB,
    input  logic        WEB,
    input  logic [31:0] BWEB,
    input  logic [9:0]  A,
    input  logic [31:0] D,
    output logic [31:0] Q
);
    assign Q = {32{CLK ^ CEB ^ WEB ^ (^BWEB) ^ (^A) ^ (^D)}};
endmodule
"""

E2_SYN_HARNESS_TMPL = """\
module e2_syn_top (
    input  logic        clock,
    input  logic [9:0]  address,
    input  logic        readEnable,
    input  logic [3:0]  writeMask,
    input  logic [31:0] writeData,
    output logic [31:0] readData
);
    DitDahE2Sram #(
        .DEPTH({depth}),
        .WIDTH(32),
        .MASK_GRANULARITY(8),
        .READ_LATENCY({latency})
    ) u_e2_sram (
        .clock     (clock),
        .address   (address),
        .readEnable(readEnable),
        .writeMask (writeMask),
        .writeData (writeData),
        .readData  (readData)
    );
endmodule
"""

SOC_HETERO_STUB_SV = """\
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
    logic sink;
    assign sink = clock_clock ^ a1Clock_clock ^ e1Clock_clock ^ e2Clock_clock ^
                  reset_reset ^ warmReset_reset ^ rtcTick_tick ^
                  dft_testMode ^ dft_scanEnable ^ dft_clockBypass ^
                  bringup_bootSel ^ bringup_rtcSel ^ bringup_resethaltreq ^ bringup_nmi ^
                  a1Power_qreqn ^
                  a1Jtag_tck ^ a1Jtag_trstN ^ a1Jtag_tms ^ a1Jtag_tdi ^
                  e1Jtag_tck ^ e1Jtag_trstN ^ e1Jtag_tms ^ e1Jtag_tdi ^
                  e2Jtag_tck ^ e2Jtag_trstN ^ e2Jtag_tms ^ e2Jtag_tdi ^
                  mem_aw_ready ^ mem_w_ready ^ mem_b_valid ^ (^mem_b_bits_id) ^ (^mem_b_bits_resp) ^
                  mem_ar_ready ^ mem_r_valid ^ (^mem_r_bits_id) ^ (^mem_r_bits_data) ^
                  (^mem_r_bits_resp) ^ mem_r_bits_last ^ uart0_rx ^ uart1_rx ^ uart2_rx;
    assign a1Power_qacceptn    = 1'b1;
    assign a1Power_qdeny       = 1'b0;
    assign a1Power_qactive     = 1'b1;
    assign a1Power_clockGateEn = 1'b0;
    assign a1Status_trap       = sink;
    assign a1Status_busy       = 1'b1;
    assign a1Status_sleep      = 1'b0;
    assign a1Status_halted     = 1'b0;
    assign a1Status_err        = 1'b0;
    assign a1Jtag_tdo          = sink;
    assign a1Jtag_tdoEnable    = 1'b0;
    assign e1Jtag_tdo          = sink;
    assign e1Jtag_tdoEnable    = 1'b0;
    assign e2Jtag_tdo          = sink;
    assign e2Jtag_tdoEnable    = 1'b0;
    assign e1Status_trap       = 1'b0;
    assign e1Status_busy       = 1'b1;
    assign e1Status_sleep      = 1'b0;
    assign e1Status_irqPending = 1'b0;
    assign e1Status_halted     = 1'b0;
    assign e1Status_err        = 1'b0;
    assign e1Status_debugWake  = 1'b0;
    assign e2Status_trap       = 1'b0;
    assign e2Status_busy       = 1'b1;
    assign e2Status_sleep      = 1'b0;
    assign e2Status_halted     = 1'b0;
    assign e2Status_err        = 1'b0;
    assign e2Status_debugWake  = 1'b0;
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


class TestReplaceMemoriesAsic(unittest.TestCase):
    def _create_fixture_rtl(self, root: Path) -> Path:
        rtl_dir = root / "rtl"
        rtl_dir.mkdir(parents=True, exist_ok=True)
        (rtl_dir / "sample_sdp_256x64.sv").write_text(SAMPLE_SDP_SV, encoding="utf-8")
        (rtl_dir / "sample_sdp_scalar_mask_64x16.sv").write_text(SAMPLE_SDP_SCALAR_MASK_SV, encoding="utf-8")
        (rtl_dir / "sample_sp_128x32.sv").write_text(SAMPLE_SP_SV, encoding="utf-8")
        (rtl_dir / "DitDahE2Sram.sv").write_text(SAMPLE_E2_SRAM_SV, encoding="utf-8")
        (rtl_dir / "plain_logic.sv").write_text(SAMPLE_NON_MEM_SV, encoding="utf-8")
        (rtl_dir / "filelist.f").write_text(
            "sample_sdp_256x64.sv\n"
            "sample_sdp_scalar_mask_64x16.sv\n"
            "sample_sp_128x32.sv\n"
            "DitDahE2Sram.sv\n"
            "plain_logic.sv\n",
            encoding="utf-8",
        )
        return rtl_dir

    def test_inventory_wrappers_and_dft_manifest(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rtl_dir = self._create_fixture_rtl(root)
            inv_path = root / "out/inventory.json"
            legacy_path = root / "out/manifest.json"
            wrap_dir = root / "out/wrappers"
            dft_path = root / "out/dft/dft_memories.json"
            macro_map_path = root / "macro_map.json"
            macro_map_path.write_text(
                json.dumps(
                    {
                        "by_module": {
                            "sample_sdp_256x64": {
                                "macro_name": "CUSTOM_SDP_256X64",
                                "dft_library": "${SRAM_LIB_DIR}/CUSTOM_SDP_256X64.lvlib",
                                "timing_library": "${SRAM_LIB_DIR}/CUSTOM_SDP_256X64.lib",
                                "verilog_model": "${SRAM_LIB_DIR}/CUSTOM_SDP_256X64.v",
                                "port_map": {
                                    "R0_clk": "CLKB",
                                    "R0_en": "CENB",
                                    "R0_addr": "AB",
                                    "R0_data": "QB",
                                    "W0_clk": "CLKA",
                                    "W0_en": "CENA",
                                    "W0_addr": "AA",
                                    "W0_data": "DA",
                                    "W0_mask": "BWENA",
                                },
                                "active_low_pins": ["CENB", "CENA", "BWENA"],
                                "strap_ties": {
                                    "MARGIN_TRIM": "3'b010",
                                    "SLEEP_N": "1'b1",
                                },
                            }
                        }
                    },
                    indent=2,
                ),
                encoding="utf-8",
            )

            proc = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--input",
                    str(rtl_dir),
                    "--manifest",
                    str(legacy_path),
                    "--inventory",
                    str(inv_path),
                    "--emit-wrappers",
                    str(wrap_dir),
                    "--dft-manifest",
                    str(dft_path),
                    "--macro-map",
                    str(macro_map_path),
                ],
                capture_output=True,
                text=True,
                check=True,
            )
            self.assertIn("Inventoried 4 SRAM macros", proc.stdout)

            # Backward-compatible inventory JSON check
            inv = json.loads(inv_path.read_text(encoding="utf-8"))
            legacy = json.loads(legacy_path.read_text(encoding="utf-8"))
            self.assertEqual(inv, legacy)
            self.assertEqual(inv["memoryCount"], 4)
            mods = {m["module"]: m for m in inv["memories"]}
            self.assertEqual(
                set(mods.keys()),
                {"sample_sdp_256x64", "sample_sdp_scalar_mask_64x16", "sample_sp_128x32", "DitDahE2Sram"},
            )
            self.assertEqual(mods["sample_sdp_256x64"]["kind"], "sdp")
            self.assertEqual((mods["sample_sdp_256x64"]["depth"], mods["sample_sdp_256x64"]["width"]), (256, 64))
            self.assertEqual(mods["sample_sp_128x32"]["kind"], "sp")
            self.assertEqual(mods["DitDahE2Sram"]["kind"], "sp_masked")

            # DFT manifest and portable relative filelist check (no absolute paths)
            dft = json.loads(dft_path.read_text(encoding="utf-8"))
            self.assertEqual(dft["memoryCount"], 4)
            self.assertEqual(dft["sramLibDirVar"], "${SRAM_LIB_DIR}")
            dft_mods = {m["module"]: m for m in dft["memories"]}
            self.assertTrue(dft_mods["sample_sdp_256x64"]["macroMapped"])
            self.assertEqual(dft_mods["sample_sdp_256x64"]["macroName"], "CUSTOM_SDP_256X64")
            self.assertEqual(dft_mods["sample_sdp_256x64"]["maskGranularity"], 8)
            self.assertEqual(dft_mods["sample_sdp_scalar_mask_64x16"]["maskGranularity"], 16)
            self.assertEqual(dft_mods["sample_sdp_256x64"]["strapTies"]["MARGIN_TRIM"], "3'b010")
            self.assertIn("${SRAM_LIB_DIR}/CUSTOM_SDP_256X64.lvlib", dft_mods["sample_sdp_256x64"]["views"]["dftLibrary"])
            self.assertFalse(dft_mods["sample_sp_128x32"]["macroMapped"])
            self.assertIn("${SRAM_LIB_DIR}/", dft_mods["sample_sp_128x32"]["views"]["dftLibrary"])

            dft_fl_lines = [
                ln.strip()
                for ln in (dft_path.parent / "sram_dft.f").read_text(encoding="utf-8").splitlines()
                if ln.strip() and not ln.strip().startswith("//")
            ]
            for entry in dft_fl_lines:
                self.assertFalse(entry.startswith("/"), f"Unexpected absolute path in sram_dft.f: {entry}")
            self.assertIn("${SRAM_LIB_DIR}/CUSTOM_SDP_256X64.v", dft_fl_lines)
            self.assertIn("../wrappers/sample_sdp_256x64_asic_wrapper.sv", dft_fl_lines)
            self.assertIn("../wrappers/DitDahE2Sram_asic_wrapper.sv", dft_fl_lines)

            # Scalar 1-bit mask wrapper must not emit illegal bit-select W0_mask[lane]
            scalar_sv = (wrap_dir / "sample_sdp_scalar_mask_64x16_asic_wrapper.sv").read_text(encoding="utf-8")
            self.assertNotIn("W0_mask[lane]", scalar_sv)
            self.assertIn("W0_en && W0_mask", scalar_sv)

            # Generated wrapper SV functional-mode lint checks via Verilator
            verilator = shutil.which("verilator")
            self.assertIsNotNone(verilator, "verilator must be installed")
            for mod_name in ("sample_sdp_256x64", "sample_sdp_scalar_mask_64x16", "sample_sp_128x32", "DitDahE2Sram"):
                wrapper_sv = wrap_dir / f"{mod_name}_asic_wrapper.sv"
                self.assertTrue(wrapper_sv.is_file())
                subprocess.run(
                    [
                        verilator,
                        "--lint-only",
                        "-Wall",
                        "-Wno-DECLFILENAME",
                        "--top-module",
                        mod_name,
                        str(wrapper_sv),
                    ],
                    check=True,
                    capture_output=True,
                    text=True,
                )

            # Verify -DSYNTHESIS macro instantiation paths lint cleanly for SDP, SP, and DitDahE2Sram (lat 1 & 2)
            mock_macro_sv = root / "mock_macros.sv"
            mock_macro_sv.write_text(MOCK_MACROS_SV, encoding="utf-8")
            for mod_name in ("sample_sdp_256x64", "sample_sp_128x32"):
                subprocess.run(
                    [
                        verilator,
                        "--lint-only",
                        "-Wall",
                        "-Wno-DECLFILENAME",
                        "-DSYNTHESIS",
                        "--top-module",
                        mod_name,
                        str(mock_macro_sv),
                        str(wrap_dir / f"{mod_name}_asic_wrapper.sv"),
                    ],
                    check=True,
                    capture_output=True,
                    text=True,
                )

            for latency in (1, 2):
                harness_sv = root / f"e2_syn_lat{latency}.sv"
                harness_sv.write_text(E2_SYN_HARNESS_TMPL.format(depth=1024, latency=latency), encoding="utf-8")
                subprocess.run(
                    [
                        verilator,
                        "--lint-only",
                        "-Wall",
                        "-Wno-DECLFILENAME",
                        "-DSYNTHESIS",
                        "--top-module",
                        "e2_syn_top",
                        str(mock_macro_sv),
                        str(wrap_dir / "DitDahE2Sram_asic_wrapper.sv"),
                        str(harness_sv),
                    ],
                    check=True,
                    capture_output=True,
                    text=True,
                )

            # Verify -DSYNTHESIS parameter-mismatch guard rejects wrong DEPTH
            bad_harness_sv = root / "e2_syn_bad_depth.sv"
            bad_harness_sv.write_text(E2_SYN_HARNESS_TMPL.format(depth=512, latency=1), encoding="utf-8")
            bad_proc = subprocess.run(
                [
                    verilator,
                    "--lint-only",
                    "-Wall",
                    "-Wno-DECLFILENAME",
                    "-DSYNTHESIS",
                    "--top-module",
                    "e2_syn_top",
                    str(mock_macro_sv),
                    str(wrap_dir / "DitDahE2Sram_asic_wrapper.sv"),
                    str(bad_harness_sv),
                ],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(bad_proc.returncode, 0, "Expected parameter-mismatch guard to fail lint")
            self.assertIn("DitDahE2Sram ASIC wrapper expects", bad_proc.stderr + bad_proc.stdout)

    def test_rejects_non_divisible_mask_width(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            rtl_dir = root / "rtl"
            rtl_dir.mkdir(parents=True, exist_ok=True)
            (rtl_dir / "sample_bad_mask_64x30.sv").write_text(SAMPLE_BAD_MASK_SV, encoding="utf-8")
            proc = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--input",
                    str(rtl_dir),
                    "--inventory",
                    str(root / "inv.json"),
                ],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("does not divide data width", proc.stderr)

    def test_verilator_lint_mpw_top_and_primitives(self) -> None:
        verilator = shutil.which("verilator")
        self.assertIsNotNone(verilator, "verilator must be installed")
        with tempfile.TemporaryDirectory() as tmp:
            stub_sv = Path(tmp) / "DitDahSocHeteroA1E1E2.sv"
            stub_sv.write_text(SOC_HETERO_STUB_SV, encoding="utf-8")
            subprocess.run(
                [
                    verilator,
                    "--lint-only",
                    "-Wall",
                    "-Wno-DECLFILENAME",
                    "--top-module",
                    "DitDahMpWTopTemplate",
                    str(PRIMITIVES_SV),
                    str(stub_sv),
                    str(MPW_TOP_SV),
                ],
                check=True,
                capture_output=True,
                text=True,
            )

    def test_generic_sdc_contains_required_clocks_and_case_analysis(self) -> None:
        sdc = GENERIC_SDC.read_text(encoding="utf-8")
        self.assertIn("create_clock -name sys_clk", sdc)
        self.assertIn("create_clock -name rtc_clk", sdc)
        self.assertIn("create_clock -name jtag_tck", sdc)
        self.assertIn("set_clock_groups -asynchronous -group {sys_clk} -group {rtc_clk} -group {jtag_tck}", sdc)
        self.assertIn("set_case_analysis 0 [get_ports {pad_test_mode_i pad_scan_en_i pad_cg_bypass_i}]", sdc)


if __name__ == "__main__":
    unittest.main()
