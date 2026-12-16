#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
"""Detached-CPU multi-master Verilator bus torture and TLC trace replay with active SVA."""

from __future__ import annotations

import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import unittest

REPO_ROOT = Path(__file__).resolve().parent.parent
FORMAL_RTL_DIR = REPO_ROOT / "build/formal_ips/rtl"
TLA_TRACES_JSON = REPO_ROOT / "build/tla/tlc_replay_traces.json"
RUN_TLA_PY = REPO_ROOT / "formal/tla/run_tla.py"

BUS_STRESS_TOP_SV = r"""// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
module DitDahSocBusStressTop (
  input  logic        clock,
  input  logic        reset,

  // Master 0: 64-bit AXI4 master (direct into 2:1 arbiter -> DitDahA1SocAxiRouter)
  output logic        m0_aw_ready,
  input  logic        m0_aw_valid,
  input  logic [1:0]  m0_aw_id,
  input  logic [33:0] m0_aw_addr,
  input  logic [7:0]  m0_aw_len,
  input  logic [2:0]  m0_aw_size,
  input  logic [1:0]  m0_aw_burst,
  output logic        m0_w_ready,
  input  logic        m0_w_valid,
  input  logic [63:0] m0_w_data,
  input  logic [7:0]  m0_w_strb,
  input  logic        m0_w_last,
  input  logic        m0_b_ready,
  output logic        m0_b_valid,
  output logic [1:0]  m0_b_id,
  output logic [1:0]  m0_b_resp,
  output logic        m0_ar_ready,
  input  logic        m0_ar_valid,
  input  logic [1:0]  m0_ar_id,
  input  logic [33:0] m0_ar_addr,
  input  logic [7:0]  m0_ar_len,
  input  logic [2:0]  m0_ar_size,
  input  logic [1:0]  m0_ar_burst,
  input  logic        m0_r_ready,
  output logic        m0_r_valid,
  output logic [1:0]  m0_r_id,
  output logic [63:0] m0_r_data,
  output logic [1:0]  m0_r_resp,
  output logic        m0_r_last,

  // Master 1: 32-bit AXI4-Lite master -> DitDahAxiLiteXbar32 -> DitDahAxiLiteToAxi4Bridge -> arbiter
  output logic        m1_aw_ready,
  input  logic        m1_aw_valid,
  input  logic [31:0] m1_aw_addr,
  input  logic [2:0]  m1_aw_prot,
  output logic        m1_w_ready,
  input  logic        m1_w_valid,
  input  logic [31:0] m1_w_data,
  input  logic [3:0]  m1_w_strb,
  input  logic        m1_b_ready,
  output logic        m1_b_valid,
  output logic [1:0]  m1_b_resp,
  output logic        m1_ar_ready,
  input  logic        m1_ar_valid,
  input  logic [31:0] m1_ar_addr,
  input  logic [2:0]  m1_ar_prot,
  input  logic        m1_r_ready,
  output logic        m1_r_valid,
  output logic [31:0] m1_r_data,
  output logic [1:0]  m1_r_resp,

  // Local 32-bit AXI4-Lite slaves on DitDahAxiLiteXbar32 (sram, clint)
  input  logic        xsram_aw_ready,
  output logic        xsram_aw_valid,
  output logic [31:0] xsram_aw_addr,
  input  logic        xsram_w_ready,
  output logic        xsram_w_valid,
  output logic [31:0] xsram_w_data,
  output logic [3:0]  xsram_w_strb,
  output logic        xsram_b_ready,
  input  logic        xsram_b_valid,
  input  logic [1:0]  xsram_b_resp,
  input  logic        xsram_ar_ready,
  output logic        xsram_ar_valid,
  output logic [31:0] xsram_ar_addr,
  output logic        xsram_r_ready,
  input  logic        xsram_r_valid,
  input  logic [31:0] xsram_r_data,
  input  logic [1:0]  xsram_r_resp,

  input  logic        xclint_aw_ready,
  output logic        xclint_aw_valid,
  output logic [31:0] xclint_aw_addr,
  input  logic        xclint_w_ready,
  output logic        xclint_w_valid,
  output logic [31:0] xclint_w_data,
  output logic [3:0]  xclint_w_strb,
  output logic        xclint_b_ready,
  input  logic        xclint_b_valid,
  input  logic [1:0]  xclint_b_resp,
  input  logic        xclint_ar_ready,
  output logic        xclint_ar_valid,
  output logic [31:0] xclint_ar_addr,
  output logic        xclint_r_ready,
  input  logic        xclint_r_valid,
  input  logic [31:0] xclint_r_data,
  input  logic [1:0]  xclint_r_resp,

  // Downstream 64-bit AXI4 slaves on DitDahA1SocAxiRouter (mem, uart, plic, stress, ubridge)
  input  logic        smem_aw_ready,    output logic        smem_aw_valid,
  output logic [1:0]  smem_aw_id,       output logic [33:0] smem_aw_addr,
  output logic [7:0]  smem_aw_len,      output logic [2:0]  smem_aw_size,
  output logic [1:0]  smem_aw_burst,
  input  logic        smem_w_ready,     output logic        smem_w_valid,
  output logic [63:0] smem_w_data,      output logic [7:0]  smem_w_strb,
  output logic        smem_w_last,
  output logic        smem_b_ready,     input  logic        smem_b_valid,
  input  logic [1:0]  smem_b_id,        input  logic [1:0]  smem_b_resp,
  input  logic        smem_ar_ready,    output logic        smem_ar_valid,
  output logic [1:0]  smem_ar_id,       output logic [33:0] smem_ar_addr,
  output logic [7:0]  smem_ar_len,      output logic [2:0]  smem_ar_size,
  output logic [1:0]  smem_ar_burst,
  output logic        smem_r_ready,     input  logic        smem_r_valid,
  input  logic [1:0]  smem_r_id,        input  logic [63:0] smem_r_data,
  input  logic [1:0]  smem_r_resp,      input  logic        smem_r_last,

  input  logic        suart_aw_ready,   output logic        suart_aw_valid,
  output logic [1:0]  suart_aw_id,      output logic [33:0] suart_aw_addr,
  output logic [7:0]  suart_aw_len,     output logic [2:0]  suart_aw_size,
  output logic [1:0]  suart_aw_burst,
  input  logic        suart_w_ready,    output logic        suart_w_valid,
  output logic [63:0] suart_w_data,     output logic [7:0]  suart_w_strb,
  output logic        suart_w_last,
  output logic        suart_b_ready,    input  logic        suart_b_valid,
  input  logic [1:0]  suart_b_id,       input  logic [1:0]  suart_b_resp,
  input  logic        suart_ar_ready,   output logic        suart_ar_valid,
  output logic [1:0]  suart_ar_id,      output logic [33:0] suart_ar_addr,
  output logic [7:0]  suart_ar_len,     output logic [2:0]  suart_ar_size,
  output logic [1:0]  suart_ar_burst,
  output logic        suart_r_ready,    input  logic        suart_r_valid,
  input  logic [1:0]  suart_r_id,       input  logic [63:0] suart_r_data,
  input  logic [1:0]  suart_r_resp,     input  logic        suart_r_last,

  input  logic        splic_aw_ready,   output logic        splic_aw_valid,
  output logic [1:0]  splic_aw_id,      output logic [33:0] splic_aw_addr,
  output logic [7:0]  splic_aw_len,     output logic [2:0]  splic_aw_size,
  output logic [1:0]  splic_aw_burst,
  input  logic        splic_w_ready,    output logic        splic_w_valid,
  output logic [63:0] splic_w_data,     output logic [7:0]  splic_w_strb,
  output logic        splic_w_last,
  output logic        splic_b_ready,    input  logic        splic_b_valid,
  input  logic [1:0]  splic_b_id,       input  logic [1:0]  splic_b_resp,
  input  logic        splic_ar_ready,   output logic        splic_ar_valid,
  output logic [1:0]  splic_ar_id,      output logic [33:0] splic_ar_addr,
  output logic [7:0]  splic_ar_len,     output logic [2:0]  splic_ar_size,
  output logic [1:0]  splic_ar_burst,
  output logic        splic_r_ready,    input  logic        splic_r_valid,
  input  logic [1:0]  splic_r_id,       input  logic [63:0] splic_r_data,
  input  logic [1:0]  splic_r_resp,     input  logic        splic_r_last,

  input  logic        sstress_aw_ready, output logic        sstress_aw_valid,
  output logic [1:0]  sstress_aw_id,    output logic [33:0] sstress_aw_addr,
  output logic [7:0]  sstress_aw_len,   output logic [2:0]  sstress_aw_size,
  output logic [1:0]  sstress_aw_burst,
  input  logic        sstress_w_ready,  output logic        sstress_w_valid,
  output logic [63:0] sstress_w_data,   output logic [7:0]  sstress_w_strb,
  output logic        sstress_w_last,
  output logic        sstress_b_ready,  input  logic        sstress_b_valid,
  input  logic [1:0]  sstress_b_id,     input  logic [1:0]  sstress_b_resp,
  input  logic        sstress_ar_ready, output logic        sstress_ar_valid,
  output logic [1:0]  sstress_ar_id,    output logic [33:0] sstress_ar_addr,
  output logic [7:0]  sstress_ar_len,   output logic [2:0]  sstress_ar_size,
  output logic [1:0]  sstress_ar_burst,
  output logic        sstress_r_ready,  input  logic        sstress_r_valid,
  input  logic [1:0]  sstress_r_id,     input  logic [63:0] sstress_r_data,
  input  logic [1:0]  sstress_r_resp,   input  logic        sstress_r_last,

  input  logic        sub_aw_ready,     output logic        sub_aw_valid,
  output logic [1:0]  sub_aw_id,        output logic [33:0] sub_aw_addr,
  output logic [7:0]  sub_aw_len,       output logic [2:0]  sub_aw_size,
  output logic [1:0]  sub_aw_burst,
  input  logic        sub_w_ready,      output logic        sub_w_valid,
  output logic [63:0] sub_w_data,       output logic [7:0]  sub_w_strb,
  output logic        sub_w_last,
  output logic        sub_b_ready,      input  logic        sub_b_valid,
  input  logic [1:0]  sub_b_id,         input  logic [1:0]  sub_b_resp,
  input  logic        sub_ar_ready,     output logic        sub_ar_valid,
  output logic [1:0]  sub_ar_id,        output logic [33:0] sub_ar_addr,
  output logic [7:0]  sub_ar_len,       output logic [2:0]  sub_ar_size,
  output logic [1:0]  sub_ar_burst,
  output logic        sub_r_ready,      input  logic        sub_r_valid,
  input  logic [1:0]  sub_r_id,         input  logic [63:0] sub_r_data,
  input  logic [1:0]  sub_r_resp,       input  logic        sub_r_last
);

  // Xbar32 uart port -> L2ABridge lite port
  logic        xb_l2a_aw_ready, xb_l2a_aw_valid;
  logic [31:0] xb_l2a_aw_addr;
  logic [2:0]  xb_l2a_aw_prot;
  logic        xb_l2a_w_ready,  xb_l2a_w_valid;
  logic [31:0] xb_l2a_w_data;
  logic [3:0]  xb_l2a_w_strb;
  logic        xb_l2a_b_ready,  xb_l2a_b_valid;
  logic [1:0]  xb_l2a_b_resp;
  logic        xb_l2a_ar_ready, xb_l2a_ar_valid;
  logic [31:0] xb_l2a_ar_addr;
  logic [2:0]  xb_l2a_ar_prot;
  logic        xb_l2a_r_ready,  xb_l2a_r_valid;
  logic [31:0] xb_l2a_r_data;
  logic [1:0]  xb_l2a_r_resp;

  logic [2:0]  xsram_aw_prot_nc, xsram_ar_prot_nc, xclint_aw_prot_nc, xclint_ar_prot_nc;

  DitDahAxiLiteXbar32 u_xbar32 (
    .clock_clock        (clock),
    .reset_reset        (reset),
    .cpu_aw_ready       (m1_aw_ready),
    .cpu_aw_valid       (m1_aw_valid),
    .cpu_aw_bits_addr   (m1_aw_addr),
    .cpu_aw_bits_prot   (m1_aw_prot),
    .cpu_w_ready        (m1_w_ready),
    .cpu_w_valid        (m1_w_valid),
    .cpu_w_bits_data    (m1_w_data),
    .cpu_w_bits_strb    (m1_w_strb),
    .cpu_b_ready        (m1_b_ready),
    .cpu_b_valid        (m1_b_valid),
    .cpu_b_bits_resp    (m1_b_resp),
    .cpu_ar_ready       (m1_ar_ready),
    .cpu_ar_valid       (m1_ar_valid),
    .cpu_ar_bits_addr   (m1_ar_addr),
    .cpu_ar_bits_prot   (m1_ar_prot),
    .cpu_r_ready        (m1_r_ready),
    .cpu_r_valid        (m1_r_valid),
    .cpu_r_bits_data    (m1_r_data),
    .cpu_r_bits_resp    (m1_r_resp),
    .sram_aw_ready      (xsram_aw_ready),
    .sram_aw_valid      (xsram_aw_valid),
    .sram_aw_bits_addr  (xsram_aw_addr),
    .sram_aw_bits_prot  (xsram_aw_prot_nc),
    .sram_w_ready       (xsram_w_ready),
    .sram_w_valid       (xsram_w_valid),
    .sram_w_bits_data   (xsram_w_data),
    .sram_w_bits_strb   (xsram_w_strb),
    .sram_b_ready       (xsram_b_ready),
    .sram_b_valid       (xsram_b_valid),
    .sram_b_bits_resp   (xsram_b_resp),
    .sram_ar_ready      (xsram_ar_ready),
    .sram_ar_valid      (xsram_ar_valid),
    .sram_ar_bits_addr  (xsram_ar_addr),
    .sram_ar_bits_prot  (xsram_ar_prot_nc),
    .sram_r_ready       (xsram_r_ready),
    .sram_r_valid       (xsram_r_valid),
    .sram_r_bits_data   (xsram_r_data),
    .sram_r_bits_resp   (xsram_r_resp),
    .clint_aw_ready     (xclint_aw_ready),
    .clint_aw_valid     (xclint_aw_valid),
    .clint_aw_bits_addr (xclint_aw_addr),
    .clint_aw_bits_prot (xclint_aw_prot_nc),
    .clint_w_ready      (xclint_w_ready),
    .clint_w_valid      (xclint_w_valid),
    .clint_w_bits_data  (xclint_w_data),
    .clint_w_bits_strb  (xclint_w_strb),
    .clint_b_ready      (xclint_b_ready),
    .clint_b_valid      (xclint_b_valid),
    .clint_b_bits_resp  (xclint_b_resp),
    .clint_ar_ready     (xclint_ar_ready),
    .clint_ar_valid     (xclint_ar_valid),
    .clint_ar_bits_addr (xclint_ar_addr),
    .clint_ar_bits_prot (xclint_ar_prot_nc),
    .clint_r_ready      (xclint_r_ready),
    .clint_r_valid      (xclint_r_valid),
    .clint_r_bits_data  (xclint_r_data),
    .clint_r_bits_resp  (xclint_r_resp),
    .uart_aw_ready      (xb_l2a_aw_ready),
    .uart_aw_valid      (xb_l2a_aw_valid),
    .uart_aw_bits_addr  (xb_l2a_aw_addr),
    .uart_aw_bits_prot  (xb_l2a_aw_prot),
    .uart_w_ready       (xb_l2a_w_ready),
    .uart_w_valid       (xb_l2a_w_valid),
    .uart_w_bits_data   (xb_l2a_w_data),
    .uart_w_bits_strb   (xb_l2a_w_strb),
    .uart_b_ready       (xb_l2a_b_ready),
    .uart_b_valid       (xb_l2a_b_valid),
    .uart_b_bits_resp   (xb_l2a_b_resp),
    .uart_ar_ready      (xb_l2a_ar_ready),
    .uart_ar_valid      (xb_l2a_ar_valid),
    .uart_ar_bits_addr  (xb_l2a_ar_addr),
    .uart_ar_bits_prot  (xb_l2a_ar_prot),
    .uart_r_ready       (xb_l2a_r_ready),
    .uart_r_valid       (xb_l2a_r_valid),
    .uart_r_bits_data   (xb_l2a_r_data),
    .uart_r_bits_resp   (xb_l2a_r_resp)
  );

  // L2ABridge AXI4 master port -> 2:1 AXI4 arbiter
  logic        l2a_aw_ready, l2a_aw_valid;
  logic [1:0]  l2a_aw_id;
  logic [33:0] l2a_aw_addr;
  logic [7:0]  l2a_aw_len;
  logic [2:0]  l2a_aw_size;
  logic [1:0]  l2a_aw_burst;
  logic        l2a_aw_lock;
  logic [3:0]  l2a_aw_cache, l2a_aw_qos, l2a_aw_region;
  logic [2:0]  l2a_aw_prot;
  logic        l2a_w_ready,  l2a_w_valid, l2a_w_last;
  logic [63:0] l2a_w_data;
  logic [7:0]  l2a_w_strb;
  logic        l2a_b_ready,  l2a_b_valid;
  logic [1:0]  l2a_b_id,     l2a_b_resp;
  logic        l2a_ar_ready, l2a_ar_valid;
  logic [1:0]  l2a_ar_id;
  logic [33:0] l2a_ar_addr;
  logic [7:0]  l2a_ar_len;
  logic [2:0]  l2a_ar_size;
  logic [1:0]  l2a_ar_burst;
  logic        l2a_ar_lock;
  logic [3:0]  l2a_ar_cache, l2a_ar_qos, l2a_ar_region;
  logic [2:0]  l2a_ar_prot;
  logic        l2a_r_ready,  l2a_r_valid, l2a_r_last;
  logic [1:0]  l2a_r_id,     l2a_r_resp;
  logic [63:0] l2a_r_data;

  DitDahAxiLiteToAxi4Bridge u_l2a (
    .clock_clock         (clock),
    .reset_reset         (reset),
    .lite_aw_ready       (xb_l2a_aw_ready),
    .lite_aw_valid       (xb_l2a_aw_valid),
    .lite_aw_bits_addr   (xb_l2a_aw_addr),
    .lite_aw_bits_prot   (xb_l2a_aw_prot),
    .lite_w_ready        (xb_l2a_w_ready),
    .lite_w_valid        (xb_l2a_w_valid),
    .lite_w_bits_data    (xb_l2a_w_data),
    .lite_w_bits_strb    (xb_l2a_w_strb),
    .lite_b_ready        (xb_l2a_b_ready),
    .lite_b_valid        (xb_l2a_b_valid),
    .lite_b_bits_resp    (xb_l2a_b_resp),
    .lite_ar_ready       (xb_l2a_ar_ready),
    .lite_ar_valid       (xb_l2a_ar_valid),
    .lite_ar_bits_addr   (xb_l2a_ar_addr),
    .lite_ar_bits_prot   (xb_l2a_ar_prot),
    .lite_r_ready        (xb_l2a_r_ready),
    .lite_r_valid        (xb_l2a_r_valid),
    .lite_r_bits_data    (xb_l2a_r_data),
    .lite_r_bits_resp    (xb_l2a_r_resp),
    .axi_aw_ready        (l2a_aw_ready),
    .axi_aw_valid        (l2a_aw_valid),
    .axi_aw_bits_id      (l2a_aw_id),
    .axi_aw_bits_addr    (l2a_aw_addr),
    .axi_aw_bits_len     (l2a_aw_len),
    .axi_aw_bits_size    (l2a_aw_size),
    .axi_aw_bits_burst   (l2a_aw_burst),
    .axi_aw_bits_lock    (l2a_aw_lock),
    .axi_aw_bits_cache   (l2a_aw_cache),
    .axi_aw_bits_prot    (l2a_aw_prot),
    .axi_aw_bits_qos     (l2a_aw_qos),
    .axi_aw_bits_region  (l2a_aw_region),
    .axi_w_ready         (l2a_w_ready),
    .axi_w_valid         (l2a_w_valid),
    .axi_w_bits_data     (l2a_w_data),
    .axi_w_bits_strb     (l2a_w_strb),
    .axi_w_bits_last     (l2a_w_last),
    .axi_b_ready         (l2a_b_ready),
    .axi_b_valid         (l2a_b_valid),
    .axi_b_bits_id       (l2a_b_id),
    .axi_b_bits_resp     (l2a_b_resp),
    .axi_ar_ready        (l2a_ar_ready),
    .axi_ar_valid        (l2a_ar_valid),
    .axi_ar_bits_id      (l2a_ar_id),
    .axi_ar_bits_addr    (l2a_ar_addr),
    .axi_ar_bits_len     (l2a_ar_len),
    .axi_ar_bits_size    (l2a_ar_size),
    .axi_ar_bits_burst   (l2a_ar_burst),
    .axi_ar_bits_lock    (l2a_ar_lock),
    .axi_ar_bits_cache   (l2a_ar_cache),
    .axi_ar_bits_prot    (l2a_ar_prot),
    .axi_ar_bits_qos     (l2a_ar_qos),
    .axi_ar_bits_region  (l2a_ar_region),
    .axi_r_ready         (l2a_r_ready),
    .axi_r_valid         (l2a_r_valid),
    .axi_r_bits_id       (l2a_r_id),
    .axi_r_bits_data     (l2a_r_data),
    .axi_r_bits_resp     (l2a_r_resp),
    .axi_r_bits_last     (l2a_r_last)
  );

  // -------------------------------------------------------------------------
  // 2:1 AXI4 Multi-Master Arbiter (independent Write & Read paths, RR fair)
  // ID bit[1] tags owner: 1'b0 = M0 ({0, m0_id[0]}), 1'b1 = M1/L2A (2'b10)
  // -------------------------------------------------------------------------
  localparam logic [1:0] W_IDLE = 2'd0, W_AW = 2'd1, W_DATA = 2'd2, W_RESP = 2'd3;
  localparam logic [1:0] R_IDLE = 2'd0, R_AR = 2'd1, R_DATA = 2'd2;

  logic [1:0] w_state, r_state;
  logic       w_owner, w_last_owner;
  logic       r_owner, r_last_owner;

  logic        rtr_aw_ready, rtr_aw_valid;
  logic [1:0]  rtr_aw_id;
  logic [33:0] rtr_aw_addr;
  logic [7:0]  rtr_aw_len;
  logic [2:0]  rtr_aw_size;
  logic [1:0]  rtr_aw_burst;
  logic        rtr_aw_lock;
  logic [3:0]  rtr_aw_cache, rtr_aw_qos, rtr_aw_region;
  logic [2:0]  rtr_aw_prot;
  logic        rtr_w_ready,  rtr_w_valid, rtr_w_last;
  logic [63:0] rtr_w_data;
  logic [7:0]  rtr_w_strb;
  logic        rtr_b_ready,  rtr_b_valid;
  logic [1:0]  rtr_b_id,     rtr_b_resp;
  logic        rtr_ar_ready, rtr_ar_valid;
  logic [1:0]  rtr_ar_id;
  logic [33:0] rtr_ar_addr;
  logic [7:0]  rtr_ar_len;
  logic [2:0]  rtr_ar_size;
  logic [1:0]  rtr_ar_burst;
  logic        rtr_ar_lock;
  logic [3:0]  rtr_ar_cache, rtr_ar_qos, rtr_ar_region;
  logic [2:0]  rtr_ar_prot;
  logic        rtr_r_ready,  rtr_r_valid, rtr_r_last;
  logic [1:0]  rtr_r_id,     rtr_r_resp;
  logic [63:0] rtr_r_data;

  always_ff @(posedge clock) begin
    if (reset) begin
      w_state      <= W_IDLE;
      w_owner      <= 1'b0;
      w_last_owner <= 1'b1;
      r_state      <= R_IDLE;
      r_owner      <= 1'b0;
      r_last_owner <= 1'b1;
    end else begin
      unique case (w_state)
        W_IDLE: begin
          if (m0_aw_valid || l2a_aw_valid) begin
            logic pick_m1;
            pick_m1 = l2a_aw_valid && (!m0_aw_valid || (w_last_owner == 1'b0));
            w_owner      <= pick_m1;
            w_last_owner <= pick_m1;
            w_state      <= W_AW;
          end
        end
        W_AW: begin
          if (rtr_aw_valid && rtr_aw_ready)
            w_state <= W_DATA;
        end
        W_DATA: begin
          if (rtr_w_valid && rtr_w_ready && rtr_w_last)
            w_state <= W_RESP;
        end
        W_RESP: begin
          if (rtr_b_valid && rtr_b_ready)
            w_state <= W_IDLE;
        end
      endcase

      unique case (r_state)
        R_IDLE: begin
          if (m0_ar_valid || l2a_ar_valid) begin
            logic pick_m1;
            pick_m1 = l2a_ar_valid && (!m0_ar_valid || (r_last_owner == 1'b0));
            r_owner      <= pick_m1;
            r_last_owner <= pick_m1;
            r_state      <= R_AR;
          end
        end
        R_AR: begin
          if (rtr_ar_valid && rtr_ar_ready)
            r_state <= R_DATA;
        end
        R_DATA: begin
          if (rtr_r_valid && rtr_r_ready && rtr_r_last)
            r_state <= R_IDLE;
        end
        default: r_state <= R_IDLE;
      endcase
    end
  end

  assign rtr_aw_valid  = (w_state == W_AW) && (w_owner ? l2a_aw_valid : m0_aw_valid);
  assign rtr_aw_id     = w_owner ? 2'b10 : {1'b0, m0_aw_id[0]};
  assign rtr_aw_addr   = w_owner ? l2a_aw_addr  : m0_aw_addr;
  assign rtr_aw_len    = w_owner ? l2a_aw_len   : m0_aw_len;
  assign rtr_aw_size   = w_owner ? l2a_aw_size  : m0_aw_size;
  assign rtr_aw_burst  = w_owner ? l2a_aw_burst : m0_aw_burst;
  assign rtr_aw_lock   = w_owner ? l2a_aw_lock  : 1'b0;
  assign rtr_aw_cache  = w_owner ? l2a_aw_cache : 4'h0;
  assign rtr_aw_prot   = w_owner ? l2a_aw_prot  : 3'h0;
  assign rtr_aw_qos    = w_owner ? l2a_aw_qos   : 4'h0;
  assign rtr_aw_region = w_owner ? l2a_aw_region : 4'h0;
  assign m0_aw_ready   = (w_state == W_AW) && !w_owner && rtr_aw_ready;
  assign l2a_aw_ready  = (w_state == W_AW) &&  w_owner && rtr_aw_ready;

  assign rtr_w_valid   = (w_state == W_DATA) && (w_owner ? l2a_w_valid : m0_w_valid);
  assign rtr_w_data    = w_owner ? l2a_w_data : m0_w_data;
  assign rtr_w_strb    = w_owner ? l2a_w_strb : m0_w_strb;
  assign rtr_w_last    = w_owner ? l2a_w_last : m0_w_last;
  assign m0_w_ready    = (w_state == W_DATA) && !w_owner && rtr_w_ready;
  assign l2a_w_ready   = (w_state == W_DATA) &&  w_owner && rtr_w_ready;

  assign m0_b_valid    = (w_state == W_RESP) && !w_owner && rtr_b_valid;
  assign m0_b_id       = {1'b0, rtr_b_id[0]};
  assign m0_b_resp     = rtr_b_resp;
  assign l2a_b_valid   = (w_state == W_RESP) &&  w_owner && rtr_b_valid;
  assign l2a_b_id      = 2'b00;
  assign l2a_b_resp    = rtr_b_resp;
  assign rtr_b_ready   = (w_state == W_RESP) && (w_owner ? l2a_b_ready : m0_b_ready);

  assign rtr_ar_valid  = (r_state == R_AR) && (r_owner ? l2a_ar_valid : m0_ar_valid);
  assign rtr_ar_id     = r_owner ? 2'b10 : {1'b0, m0_ar_id[0]};
  assign rtr_ar_addr   = r_owner ? l2a_ar_addr  : m0_ar_addr;
  assign rtr_ar_len    = r_owner ? l2a_ar_len   : m0_ar_len;
  assign rtr_ar_size   = r_owner ? l2a_ar_size  : m0_ar_size;
  assign rtr_ar_burst  = r_owner ? l2a_ar_burst : m0_ar_burst;
  assign rtr_ar_lock   = r_owner ? l2a_ar_lock  : 1'b0;
  assign rtr_ar_cache  = r_owner ? l2a_ar_cache : 4'h0;
  assign rtr_ar_prot   = r_owner ? l2a_ar_prot  : 3'h0;
  assign rtr_ar_qos    = r_owner ? l2a_ar_qos   : 4'h0;
  assign rtr_ar_region = r_owner ? l2a_ar_region : 4'h0;
  assign m0_ar_ready   = (r_state == R_AR) && !r_owner && rtr_ar_ready;
  assign l2a_ar_ready  = (r_state == R_AR) &&  r_owner && rtr_ar_ready;

  assign m0_r_valid    = (r_state == R_DATA) && !r_owner && rtr_r_valid;
  assign m0_r_id       = {1'b0, rtr_r_id[0]};
  assign m0_r_data     = rtr_r_data;
  assign m0_r_resp     = rtr_r_resp;
  assign m0_r_last     = rtr_r_last;
  assign l2a_r_valid   = (r_state == R_DATA) &&  r_owner && rtr_r_valid;
  assign l2a_r_id      = 2'b00;
  assign l2a_r_data    = rtr_r_data;
  assign l2a_r_resp    = rtr_r_resp;
  assign l2a_r_last    = rtr_r_last;
  assign rtr_r_ready   = (r_state == R_DATA) && (r_owner ? l2a_r_ready : m0_r_ready);

  // Arbiter response-ownership safety assertions
  arb_b_owner_id_match:
    assert property (@(posedge clock) reset || !rtr_b_valid || (rtr_b_id[1] == w_owner));
  arb_r_owner_id_match:
    assert property (@(posedge clock) reset || !rtr_r_valid || (rtr_r_id[1] == r_owner));
  arb_b_no_cross_route:
    assert property (@(posedge clock) reset || !(m0_b_valid && l2a_b_valid));
  arb_r_no_cross_route:
    assert property (@(posedge clock) reset || !(m0_r_valid && l2a_r_valid));

  DitDahA1SocAxiRouter u_a1_router (
    .clock_clock            (clock),
    .reset_reset            (reset),
    .cpu_aw_ready           (rtr_aw_ready),
    .cpu_aw_valid           (rtr_aw_valid),
    .cpu_aw_bits_id         (rtr_aw_id),
    .cpu_aw_bits_addr       (rtr_aw_addr),
    .cpu_aw_bits_len        (rtr_aw_len),
    .cpu_aw_bits_size       (rtr_aw_size),
    .cpu_aw_bits_burst      (rtr_aw_burst),
    .cpu_aw_bits_lock       (rtr_aw_lock),
    .cpu_aw_bits_cache      (rtr_aw_cache),
    .cpu_aw_bits_prot       (rtr_aw_prot),
    .cpu_aw_bits_qos        (rtr_aw_qos),
    .cpu_aw_bits_region     (rtr_aw_region),
    .cpu_w_ready            (rtr_w_ready),
    .cpu_w_valid            (rtr_w_valid),
    .cpu_w_bits_data        (rtr_w_data),
    .cpu_w_bits_strb        (rtr_w_strb),
    .cpu_w_bits_last        (rtr_w_last),
    .cpu_b_ready            (rtr_b_ready),
    .cpu_b_valid            (rtr_b_valid),
    .cpu_b_bits_id          (rtr_b_id),
    .cpu_b_bits_resp        (rtr_b_resp),
    .cpu_ar_ready           (rtr_ar_ready),
    .cpu_ar_valid           (rtr_ar_valid),
    .cpu_ar_bits_id         (rtr_ar_id),
    .cpu_ar_bits_addr       (rtr_ar_addr),
    .cpu_ar_bits_len        (rtr_ar_len),
    .cpu_ar_bits_size       (rtr_ar_size),
    .cpu_ar_bits_burst      (rtr_ar_burst),
    .cpu_ar_bits_lock       (rtr_ar_lock),
    .cpu_ar_bits_cache      (rtr_ar_cache),
    .cpu_ar_bits_prot       (rtr_ar_prot),
    .cpu_ar_bits_qos        (rtr_ar_qos),
    .cpu_ar_bits_region     (rtr_ar_region),
    .cpu_r_ready            (rtr_r_ready),
    .cpu_r_valid            (rtr_r_valid),
    .cpu_r_bits_id          (rtr_r_id),
    .cpu_r_bits_data        (rtr_r_data),
    .cpu_r_bits_resp        (rtr_r_resp),
    .cpu_r_bits_last        (rtr_r_last),

    .mem_aw_ready           (smem_aw_ready),
    .mem_aw_valid           (smem_aw_valid),
    .mem_aw_bits_id         (smem_aw_id),
    .mem_aw_bits_addr       (smem_aw_addr),
    .mem_aw_bits_len        (smem_aw_len),
    .mem_aw_bits_size       (smem_aw_size),
    .mem_aw_bits_burst      (smem_aw_burst),
    .mem_aw_bits_lock       (),
    .mem_aw_bits_cache      (),
    .mem_aw_bits_prot       (),
    .mem_aw_bits_qos        (),
    .mem_aw_bits_region     (),
    .mem_w_ready            (smem_w_ready),
    .mem_w_valid            (smem_w_valid),
    .mem_w_bits_data        (smem_w_data),
    .mem_w_bits_strb        (smem_w_strb),
    .mem_w_bits_last        (smem_w_last),
    .mem_b_ready            (smem_b_ready),
    .mem_b_valid            (smem_b_valid),
    .mem_b_bits_id          (smem_b_id),
    .mem_b_bits_resp        (smem_b_resp),
    .mem_ar_ready           (smem_ar_ready),
    .mem_ar_valid           (smem_ar_valid),
    .mem_ar_bits_id         (smem_ar_id),
    .mem_ar_bits_addr       (smem_ar_addr),
    .mem_ar_bits_len        (smem_ar_len),
    .mem_ar_bits_size       (smem_ar_size),
    .mem_ar_bits_burst      (smem_ar_burst),
    .mem_ar_bits_lock       (),
    .mem_ar_bits_cache      (),
    .mem_ar_bits_prot       (),
    .mem_ar_bits_qos        (),
    .mem_ar_bits_region     (),
    .mem_r_ready            (smem_r_ready),
    .mem_r_valid            (smem_r_valid),
    .mem_r_bits_id          (smem_r_id),
    .mem_r_bits_data        (smem_r_data),
    .mem_r_bits_resp        (smem_r_resp),
    .mem_r_bits_last        (smem_r_last),

    .uart_aw_ready          (suart_aw_ready),
    .uart_aw_valid          (suart_aw_valid),
    .uart_aw_bits_id        (suart_aw_id),
    .uart_aw_bits_addr      (suart_aw_addr),
    .uart_aw_bits_len       (suart_aw_len),
    .uart_aw_bits_size      (suart_aw_size),
    .uart_aw_bits_burst     (suart_aw_burst),
    .uart_aw_bits_lock      (),
    .uart_aw_bits_cache     (),
    .uart_aw_bits_prot      (),
    .uart_aw_bits_qos       (),
    .uart_aw_bits_region    (),
    .uart_w_ready           (suart_w_ready),
    .uart_w_valid           (suart_w_valid),
    .uart_w_bits_data       (suart_w_data),
    .uart_w_bits_strb       (suart_w_strb),
    .uart_w_bits_last       (suart_w_last),
    .uart_b_ready           (suart_b_ready),
    .uart_b_valid           (suart_b_valid),
    .uart_b_bits_id         (suart_b_id),
    .uart_b_bits_resp       (suart_b_resp),
    .uart_ar_ready          (suart_ar_ready),
    .uart_ar_valid          (suart_ar_valid),
    .uart_ar_bits_id        (suart_ar_id),
    .uart_ar_bits_addr      (suart_ar_addr),
    .uart_ar_bits_len       (suart_ar_len),
    .uart_ar_bits_size      (suart_ar_size),
    .uart_ar_bits_burst     (suart_ar_burst),
    .uart_ar_bits_lock      (),
    .uart_ar_bits_cache     (),
    .uart_ar_bits_prot      (),
    .uart_ar_bits_qos       (),
    .uart_ar_bits_region    (),
    .uart_r_ready           (suart_r_ready),
    .uart_r_valid           (suart_r_valid),
    .uart_r_bits_id         (suart_r_id),
    .uart_r_bits_data       (suart_r_data),
    .uart_r_bits_resp       (suart_r_resp),
    .uart_r_bits_last       (suart_r_last),

    .plic_aw_ready          (splic_aw_ready),
    .plic_aw_valid          (splic_aw_valid),
    .plic_aw_bits_id        (splic_aw_id),
    .plic_aw_bits_addr      (splic_aw_addr),
    .plic_aw_bits_len       (splic_aw_len),
    .plic_aw_bits_size      (splic_aw_size),
    .plic_aw_bits_burst     (splic_aw_burst),
    .plic_aw_bits_lock      (),
    .plic_aw_bits_cache     (),
    .plic_aw_bits_prot      (),
    .plic_aw_bits_qos       (),
    .plic_aw_bits_region    (),
    .plic_w_ready           (splic_w_ready),
    .plic_w_valid           (splic_w_valid),
    .plic_w_bits_data       (splic_w_data),
    .plic_w_bits_strb       (splic_w_strb),
    .plic_w_bits_last       (splic_w_last),
    .plic_b_ready           (splic_b_ready),
    .plic_b_valid           (splic_b_valid),
    .plic_b_bits_id         (splic_b_id),
    .plic_b_bits_resp       (splic_b_resp),
    .plic_ar_ready          (splic_ar_ready),
    .plic_ar_valid          (splic_ar_valid),
    .plic_ar_bits_id        (splic_ar_id),
    .plic_ar_bits_addr      (splic_ar_addr),
    .plic_ar_bits_len       (splic_ar_len),
    .plic_ar_bits_size      (splic_ar_size),
    .plic_ar_bits_burst     (splic_ar_burst),
    .plic_ar_bits_lock      (),
    .plic_ar_bits_cache     (),
    .plic_ar_bits_prot      (),
    .plic_ar_bits_qos       (),
    .plic_ar_bits_region    (),
    .plic_r_ready           (splic_r_ready),
    .plic_r_valid           (splic_r_valid),
    .plic_r_bits_id         (splic_r_id),
    .plic_r_bits_data       (splic_r_data),
    .plic_r_bits_resp       (splic_r_resp),
    .plic_r_bits_last       (splic_r_last),

    .stress_aw_ready        (sstress_aw_ready),
    .stress_aw_valid        (sstress_aw_valid),
    .stress_aw_bits_id      (sstress_aw_id),
    .stress_aw_bits_addr    (sstress_aw_addr),
    .stress_aw_bits_len     (sstress_aw_len),
    .stress_aw_bits_size    (sstress_aw_size),
    .stress_aw_bits_burst   (sstress_aw_burst),
    .stress_aw_bits_lock    (),
    .stress_aw_bits_cache   (),
    .stress_aw_bits_prot    (),
    .stress_aw_bits_qos     (),
    .stress_aw_bits_region  (),
    .stress_w_ready         (sstress_w_ready),
    .stress_w_valid         (sstress_w_valid),
    .stress_w_bits_data     (sstress_w_data),
    .stress_w_bits_strb     (sstress_w_strb),
    .stress_w_bits_last     (sstress_w_last),
    .stress_b_ready         (sstress_b_ready),
    .stress_b_valid         (sstress_b_valid),
    .stress_b_bits_id       (sstress_b_id),
    .stress_b_bits_resp     (sstress_b_resp),
    .stress_ar_ready        (sstress_ar_ready),
    .stress_ar_valid        (sstress_ar_valid),
    .stress_ar_bits_id      (sstress_ar_id),
    .stress_ar_bits_addr    (sstress_ar_addr),
    .stress_ar_bits_len     (sstress_ar_len),
    .stress_ar_bits_size    (sstress_ar_size),
    .stress_ar_bits_burst   (sstress_ar_burst),
    .stress_ar_bits_lock    (),
    .stress_ar_bits_cache   (),
    .stress_ar_bits_prot    (),
    .stress_ar_bits_qos     (),
    .stress_ar_bits_region  (),
    .stress_r_ready         (sstress_r_ready),
    .stress_r_valid         (sstress_r_valid),
    .stress_r_bits_id       (sstress_r_id),
    .stress_r_bits_data     (sstress_r_data),
    .stress_r_bits_resp     (sstress_r_resp),
    .stress_r_bits_last     (sstress_r_last),

    .ubridge_aw_ready       (sub_aw_ready),
    .ubridge_aw_valid       (sub_aw_valid),
    .ubridge_aw_bits_id     (sub_aw_id),
    .ubridge_aw_bits_addr   (sub_aw_addr),
    .ubridge_aw_bits_len    (sub_aw_len),
    .ubridge_aw_bits_size   (sub_aw_size),
    .ubridge_aw_bits_burst  (sub_aw_burst),
    .ubridge_aw_bits_lock   (),
    .ubridge_aw_bits_cache  (),
    .ubridge_aw_bits_prot   (),
    .ubridge_aw_bits_qos    (),
    .ubridge_aw_bits_region (),
    .ubridge_w_ready        (sub_w_ready),
    .ubridge_w_valid        (sub_w_valid),
    .ubridge_w_bits_data    (sub_w_data),
    .ubridge_w_bits_strb    (sub_w_strb),
    .ubridge_w_bits_last    (sub_w_last),
    .ubridge_b_ready        (sub_b_ready),
    .ubridge_b_valid        (sub_b_valid),
    .ubridge_b_bits_id      (sub_b_id),
    .ubridge_b_bits_resp    (sub_b_resp),
    .ubridge_ar_ready       (sub_ar_ready),
    .ubridge_ar_valid       (sub_ar_valid),
    .ubridge_ar_bits_id     (sub_ar_id),
    .ubridge_ar_bits_addr   (sub_ar_addr),
    .ubridge_ar_bits_len    (sub_ar_len),
    .ubridge_ar_bits_size   (sub_ar_size),
    .ubridge_ar_bits_burst  (sub_ar_burst),
    .ubridge_ar_bits_lock   (),
    .ubridge_ar_bits_cache  (),
    .ubridge_ar_bits_prot   (),
    .ubridge_ar_bits_qos    (),
    .ubridge_ar_bits_region (),
    .ubridge_r_ready        (sub_r_ready),
    .ubridge_r_valid        (sub_r_valid),
    .ubridge_r_bits_id      (sub_r_id),
    .ubridge_r_bits_data    (sub_r_data),
    .ubridge_r_bits_resp    (sub_r_resp),
    .ubridge_r_bits_last    (sub_r_last)
  );
endmodule
"""

BUS_STRESS_TB_CPP = r"""// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>
#include "VDitDahSocBusStressTop.h"
#include "verilated.h"

namespace {

struct XorShift64 {
    uint64_t s;
    explicit XorShift64(uint64_t seed) : s(seed ? seed : 0x9E3779B97F4A7C15ULL) {}
    uint64_t next() {
        uint64_t x = s;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        return s = x;
    }
    bool chance(int pct) { return static_cast<int>(next() % 100ULL) < pct; }
};

struct StallProfile {
    int aw_stall_pct;
    int w_stall_pct;
    int b_delay_pct;
    int ar_stall_pct;
    int r_delay_pct;
    int m_bready_stall_pct;
    int m_rready_stall_pct;
};

struct M0WrDriver {
    bool active = false, aw_done = false, w_done = false, unmapped = false;
    int aw_delay = 0, w_delay = 0;
    uint64_t addr = 0;
    uint8_t id = 0, len = 0, size = 3, burst = 1, w_beat = 0;
    std::vector<uint64_t> data;
    std::vector<uint8_t> strb;
    int wait_cycles = 0;
    uint64_t completed = 0, bursts = 0, decerrs = 0, w_before_aw_cnt = 0;
};

struct M0RdDriver {
    bool active = false, ar_done = false, unmapped = false;
    uint64_t addr = 0;
    uint8_t id = 0, len = 0, size = 3, burst = 1, r_beat = 0;
    int wait_cycles = 0;
    uint64_t completed = 0, bursts = 0, decerrs = 0;
};

struct M1WrDriver {
    bool active = false, aw_done = false, w_done = false, unmapped = false;
    int aw_delay = 0, w_delay = 0;
    uint32_t addr = 0, data = 0;
    uint8_t strb = 0xFu;
    int wait_cycles = 0;
    uint64_t completed = 0, bridged = 0, local_cnt = 0, decerrs = 0, w_before_aw_cnt = 0;
};

struct M1RdDriver {
    bool active = false, ar_done = false, unmapped = false;
    uint32_t addr = 0;
    int wait_cycles = 0;
    uint64_t completed = 0, bridged = 0, local_cnt = 0, decerrs = 0;
};

struct MasterObs {
    const M0WrDriver* m0w = nullptr;
    const M0RdDriver* m0r = nullptr;
    const M1WrDriver* m1w = nullptr;
    const M1RdDriver* m1r = nullptr;
};

// 32-bit AXI4-Lite slave with independent master-driven golden memory and channel checks
struct AxiLiteSlave {
    const char* name;
    uint32_t base;
    uint32_t region_size;
    std::vector<uint8_t> mem;
    std::vector<uint8_t> golden;

    bool aw_held = false, w_held = false;
    uint32_t aw_addr = 0, w_data = 0;
    uint8_t w_strb = 0;
    bool b_pending = false, b_valid = false;
    bool r_pending = false, r_valid = false;
    uint32_t r_data = 0;

    bool cur_awready = false, cur_wready = false, cur_arready = false;
    uint64_t wr_commits = 0, rd_commits = 0;

    AxiLiteSlave(const char* n, uint32_t b, uint32_t rsz, size_t backing_bytes)
        : name(n), base(b), region_size(rsz), mem(backing_bytes, 0), golden(backing_bytes, 0) {}

    void reset() {
        std::fill(mem.begin(), mem.end(), 0);
        std::fill(golden.begin(), golden.end(), 0);
        aw_held = w_held = b_pending = b_valid = r_pending = r_valid = false;
        aw_addr = w_data = r_data = 0;
        w_strb = 0;
        cur_awready = cur_wready = cur_arready = false;
        wr_commits = rd_commits = 0;
    }

    uint32_t read32_from(const std::vector<uint8_t>& buf, uint32_t addr) const {
        size_t off = static_cast<size_t>((addr - base) & ~3u) % buf.size();
        uint32_t v = 0;
        for (int i = 0; i < 4; ++i) v |= static_cast<uint32_t>(buf[off + i]) << (8 * i);
        return v;
    }

    uint32_t read32(uint32_t addr) const { return read32_from(mem, addr); }
    uint32_t read32_golden(uint32_t addr) const { return read32_from(golden, addr); }

    void write32_to(std::vector<uint8_t>& buf, uint32_t addr, uint32_t data, uint8_t strb) {
        size_t off = static_cast<size_t>((addr - base) & ~3u) % buf.size();
        for (int i = 0; i < 4; ++i) {
            if (strb & (1u << i)) {
                buf[off + i] = static_cast<uint8_t>((data >> (8 * i)) & 0xFFu);
            }
        }
    }

    void prep_drive(XorShift64& rng, const StallProfile& sp,
                    uint8_t& awready, uint8_t& wready, uint8_t& bvalid, uint8_t& bresp,
                    uint8_t& arready, uint8_t& rvalid, uint32_t& rdata, uint8_t& rresp) {
        cur_awready = (!aw_held && !b_pending && !b_valid) && !rng.chance(sp.aw_stall_pct);
        cur_wready  = (!w_held && !b_pending && !b_valid) && !rng.chance(sp.w_stall_pct);
        cur_arready = (!r_pending && !r_valid) && !rng.chance(sp.ar_stall_pct);
        awready = cur_awready ? 1 : 0;
        wready  = cur_wready ? 1 : 0;
        bvalid  = b_valid ? 1 : 0;
        bresp   = 0;
        arready = cur_arready ? 1 : 0;
        rvalid  = r_valid ? 1 : 0;
        rdata   = r_data;
        rresp   = 0;
    }

    bool on_posedge(XorShift64& rng, const StallProfile& sp, const MasterObs* obs,
                    uint8_t awvalid, uint32_t in_awaddr,
                    uint8_t wvalid, uint32_t in_wdata, uint8_t in_wstrb,
                    uint8_t bready, uint8_t arvalid, uint32_t in_araddr, uint8_t rready,
                    uint32_t& out_exp_rdata, bool& out_rd_sampled) {
        out_rd_sampled = false;
        if (b_valid && bready) b_valid = false;
        if (b_pending && !b_valid && !rng.chance(sp.b_delay_pct)) {
            b_pending = false;
            b_valid = true;
        }
        bool aw_fire = awvalid && cur_awready;
        bool w_fire  = wvalid && cur_wready;
        if (aw_fire) {
            if (in_awaddr < base || in_awaddr >= base + region_size) {
                std::cerr << "FAIL: " << name << " AW out of range: 0x" << std::hex << in_awaddr << std::dec << "\n";
                return false;
            }
            if (obs && obs->m1w) {
                if (!obs->m1w->active || obs->m1w->unmapped || in_awaddr != obs->m1w->addr) {
                    std::cerr << "FAIL: " << name << " AW mismatch got=0x" << std::hex << in_awaddr
                              << " exp=0x" << obs->m1w->addr << std::dec << "\n";
                    return false;
                }
            }
            aw_addr = in_awaddr;
            aw_held = true;
        }
        if (w_fire) {
            if (obs && obs->m1w) {
                if (!obs->m1w->active || obs->m1w->unmapped ||
                    in_wdata != obs->m1w->data || in_wstrb != obs->m1w->strb) {
                    std::cerr << "FAIL: " << name << " W mismatch got data=0x" << std::hex << in_wdata
                              << " strb=0x" << int(in_wstrb) << " exp data=0x" << obs->m1w->data
                              << " strb=0x" << int(obs->m1w->strb) << std::dec << "\n";
                    return false;
                }
            }
            w_data = in_wdata;
            w_strb = in_wstrb;
            w_held = true;
        }
        if (aw_held && w_held) {
            write32_to(mem, aw_addr, w_data, w_strb);
            if (obs && obs->m1w) {
                // Independent master-driven golden memory update (never reads DUT signals)
                write32_to(golden, obs->m1w->addr, obs->m1w->data, obs->m1w->strb);
            }
            aw_held = false;
            w_held = false;
            b_pending = true;
            ++wr_commits;
        }

        if (r_valid && rready) r_valid = false;
        if (r_pending && !r_valid && !rng.chance(sp.r_delay_pct)) {
            r_pending = false;
            r_valid = true;
        }
        if (arvalid && cur_arready) {
            if (in_araddr < base || in_araddr >= base + region_size) {
                std::cerr << "FAIL: " << name << " AR out of range: 0x" << std::hex << in_araddr << std::dec << "\n";
                return false;
            }
            if (obs && obs->m1r) {
                if (!obs->m1r->active || obs->m1r->unmapped || in_araddr != obs->m1r->addr) {
                    std::cerr << "FAIL: " << name << " AR mismatch got=0x" << std::hex << in_araddr
                              << " exp=0x" << obs->m1r->addr << std::dec << "\n";
                    return false;
                }
            }
            r_data = read32(in_araddr);
            out_exp_rdata = (obs && obs->m1r) ? read32_golden(obs->m1r->addr) : r_data;
            out_rd_sampled = true;
            r_pending = true;
            ++rd_commits;
        }
        return true;
    }
};

// 64-bit AXI4 slave with multi-beat burst support, master handshake checks, and independent golden storage
struct Axi4Slave {
    const char* name;
    bool allow_bridge_m1;
    uint64_t base0, size0;
    uint64_t base1, size1;
    std::vector<uint8_t> mem0, golden0;
    std::vector<uint8_t> mem1, golden1;

    bool w_active = false, b_pending = false, b_valid = false;
    uint64_t w_addr = 0, g_w_addr = 0;
    uint8_t w_id = 0, w_size = 3, w_burst = 1, w_len = 0, w_rem = 0;

    bool r_active = false, r_valid = false;
    uint64_t r_addr = 0, g_r_addr = 0, r_data = 0;
    uint8_t r_id = 0, r_size = 3, r_burst = 1, r_len = 0, r_rem = 0;
    uint8_t g_r_size = 3, g_r_burst = 1, g_r_len = 0;

    bool cur_awready = false, cur_wready = false, cur_arready = false;
    uint64_t wr_commits = 0, rd_beats = 0;
    bool inject_corrupt = false;

    Axi4Slave(const char* n, bool allow_m1, uint64_t b0, uint64_t s0, size_t backing0,
              uint64_t b1 = 0, uint64_t s1 = 0, size_t backing1 = 0)
        : name(n), allow_bridge_m1(allow_m1), base0(b0), size0(s0), base1(b1), size1(s1),
          mem0(backing0, 0), golden0(backing0, 0), mem1(backing1, 0), golden1(backing1, 0) {}

    void reset() {
        std::fill(mem0.begin(), mem0.end(), 0);
        std::fill(golden0.begin(), golden0.end(), 0);
        std::fill(mem1.begin(), mem1.end(), 0);
        std::fill(golden1.begin(), golden1.end(), 0);
        w_active = b_pending = b_valid = r_active = r_valid = false;
        cur_awready = cur_wready = cur_arready = false;
        wr_commits = rd_beats = 0;
    }

    bool in_range(uint64_t addr) const {
        if (addr >= base0 && addr < base0 + size0) return true;
        if (size1 > 0 && addr >= base1 && addr < base1 + size1) return true;
        return false;
    }

    uint8_t* ptr_in(std::vector<uint8_t>& b0v, std::vector<uint8_t>& b1v, uint64_t addr) const {
        uint64_t aligned = addr & ~7ULL;
        if (aligned >= base0 && aligned < base0 + size0) {
            return &b0v[static_cast<size_t>((aligned - base0) % b0v.size())];
        }
        if (size1 > 0 && aligned >= base1 && aligned < base1 + size1) {
            return &b1v[static_cast<size_t>((aligned - base1) % b1v.size())];
        }
        return nullptr;
    }

    uint64_t read64_from(std::vector<uint8_t>& b0v, std::vector<uint8_t>& b1v, uint64_t addr) const {
        uint8_t* p = ptr_in(b0v, b1v, addr);
        if (!p) return 0;
        uint64_t v = 0;
        for (int b = 0; b < 8; ++b) v |= static_cast<uint64_t>(p[b]) << (8 * b);
        return v;
    }

    uint64_t read64(uint64_t addr) { return read64_from(mem0, mem1, addr); }
    uint64_t read64_golden(uint64_t addr) { return read64_from(golden0, golden1, addr); }

    void write64_to(std::vector<uint8_t>& b0v, std::vector<uint8_t>& b1v,
                    uint64_t addr, uint64_t data, uint8_t strb) {
        uint8_t* p = ptr_in(b0v, b1v, addr);
        if (!p) return;
        for (int b = 0; b < 8; ++b) {
            if (strb & (1u << b)) p[b] = static_cast<uint8_t>((data >> (8 * b)) & 0xFFu);
        }
    }

    static uint64_t next_beat_addr(uint64_t addr, uint8_t size, uint8_t burst, uint8_t len) {
        uint64_t step = 1ULL << size;
        if (burst == 1) return addr + step;
        if (burst == 2) {
            uint64_t mask = ((static_cast<uint64_t>(len) + 1ULL) * step) - 1ULL;
            return (addr & ~mask) | ((addr + step) & mask);
        }
        return addr;
    }

    void prep_drive(XorShift64& rng, const StallProfile& sp,
                    uint8_t& awready, uint8_t& wready,
                    uint8_t& bvalid, uint8_t& bid, uint8_t& bresp,
                    uint8_t& arready, uint8_t& rvalid, uint8_t& rid,
                    uint64_t& rdata, uint8_t& rresp, uint8_t& rlast) {
        cur_awready = (!w_active && !b_pending && !b_valid) && !rng.chance(sp.aw_stall_pct);
        cur_wready  = w_active && !rng.chance(sp.w_stall_pct);
        cur_arready = !r_active && !rng.chance(sp.ar_stall_pct);

        awready = cur_awready ? 1 : 0;
        wready  = cur_wready ? 1 : 0;
        bvalid  = b_valid ? 1 : 0;
        bid     = w_id;
        bresp   = 0;
        arready = cur_arready ? 1 : 0;
        rvalid  = r_valid ? 1 : 0;
        rid     = r_id;
        rdata   = r_data;
        rresp   = 0;
        rlast   = (r_valid && r_rem == 0) ? 1 : 0;
    }

    struct ReadSample {
        bool valid = false;
        uint8_t owner = 0; // id[1]
        uint8_t id = 0;
        uint64_t exp_addr = 0;
        uint64_t exp_data = 0;
        bool last = false;
    };

    bool on_posedge(XorShift64& rng, const StallProfile& sp, const MasterObs* obs,
                    uint8_t awvalid, uint8_t in_awid, uint64_t in_awaddr,
                    uint8_t in_awlen, uint8_t in_awsize, uint8_t in_awburst,
                    uint8_t wvalid, uint64_t in_wdata, uint8_t in_wstrb, uint8_t in_wlast,
                    uint8_t bready,
                    uint8_t arvalid, uint8_t in_arid, uint64_t in_araddr,
                    uint8_t in_arlen, uint8_t in_arsize, uint8_t in_arburst,
                    uint8_t rready,
                    ReadSample& rs_out) {
        rs_out = ReadSample{};
        if (b_valid && bready) b_valid = false;
        if (b_pending && !b_valid && !rng.chance(sp.b_delay_pct)) {
            b_pending = false;
            b_valid = true;
        }

        if (awvalid && cur_awready) {
            if (!in_range(in_awaddr)) {
                std::cerr << "FAIL: " << name << " AW out of range: 0x" << std::hex << in_awaddr << std::dec << "\n";
                return false;
            }
            if (obs) {
                uint8_t owner = (in_awid >> 1) & 1u;
                if (owner == 0) {
                    if (!obs->m0w || !obs->m0w->active || obs->m0w->unmapped ||
                        in_awid != (obs->m0w->id & 1u) || in_awaddr != obs->m0w->addr ||
                        in_awlen != obs->m0w->len || in_awsize != obs->m0w->size ||
                        in_awburst != obs->m0w->burst) {
                        std::cerr << "FAIL: " << name << " M0 AW mismatch got addr=0x" << std::hex << in_awaddr
                                  << " id=" << std::dec << int(in_awid) << " len=" << int(in_awlen)
                                  << " size=" << int(in_awsize) << " burst=" << int(in_awburst) << "\n";
                        return false;
                    }
                    g_w_addr = obs->m0w->addr;
                } else {
                    if (!allow_bridge_m1 || !obs->m1w || !obs->m1w->active || obs->m1w->unmapped ||
                        in_awid != 2u || in_awaddr != static_cast<uint64_t>(obs->m1w->addr) ||
                        in_awlen != 0u || in_awsize != 2u || in_awburst != 1u) {
                        std::cerr << "FAIL: " << name << " M1/L2A AW mismatch got addr=0x" << std::hex << in_awaddr
                                  << " id=" << std::dec << int(in_awid) << " len=" << int(in_awlen)
                                  << " size=" << int(in_awsize) << " burst=" << int(in_awburst) << "\n";
                        return false;
                    }
                    g_w_addr = static_cast<uint64_t>(obs->m1w->addr);
                }
            }
            w_active = true;
            w_id = in_awid;
            w_addr = in_awaddr;
            w_len = w_rem = in_awlen;
            w_size = in_awsize;
            w_burst = in_awburst;
        } else if (w_active && wvalid && cur_wready) {
            // Check narrow L2A lane-strobe hygiene for M1 (id[1] == 1)
            if (w_id & 2u) {
                bool hi = ((w_addr >> 2) & 1ULL) != 0ULL;
                if (hi && (in_wstrb & 0x0Fu) != 0) {
                    std::cerr << "FAIL: L2A high-lane write leaked low strobe 0x" << std::hex << int(in_wstrb) << std::dec << "\n";
                    return false;
                }
                if (!hi && (in_wstrb & 0xF0u) != 0) {
                    std::cerr << "FAIL: L2A low-lane write leaked high strobe 0x" << std::hex << int(in_wstrb) << std::dec << "\n";
                    return false;
                }
            }
            if (obs) {
                size_t beat_idx = static_cast<size_t>(w_len - w_rem);
                uint8_t owner = (w_id >> 1) & 1u;
                if (owner == 0) {
                    if (!obs->m0w || !obs->m0w->active || beat_idx >= obs->m0w->data.size() ||
                        in_wdata != obs->m0w->data[beat_idx] || in_wstrb != obs->m0w->strb[beat_idx] ||
                        in_wlast != (beat_idx == obs->m0w->len ? 1u : 0u)) {
                        std::cerr << "FAIL: " << name << " M0 W beat mismatch beat=" << beat_idx
                                  << " got data=0x" << std::hex << in_wdata << " strb=0x" << int(in_wstrb)
                                  << " last=" << std::dec << int(in_wlast) << "\n";
                        return false;
                    }
                    // Independent master-driven golden memory update
                    write64_to(golden0, golden1, g_w_addr, obs->m0w->data[beat_idx], obs->m0w->strb[beat_idx]);
                    g_w_addr = next_beat_addr(g_w_addr, obs->m0w->size, obs->m0w->burst, obs->m0w->len);
                } else {
                    if (!obs->m1w || !obs->m1w->active || beat_idx != 0u || in_wlast != 1u) {
                        std::cerr << "FAIL: " << name << " M1/L2A W beat framing mismatch\n";
                        return false;
                    }
                    bool hi = ((obs->m1w->addr >> 2) & 1u) != 0u;
                    uint64_t exp_wdata = hi ? (static_cast<uint64_t>(obs->m1w->data) << 32)
                                            : static_cast<uint64_t>(obs->m1w->data);
                    uint8_t exp_wstrb = hi ? static_cast<uint8_t>((obs->m1w->strb & 0xFu) << 4)
                                           : static_cast<uint8_t>(obs->m1w->strb & 0xFu);
                    if (in_wdata != exp_wdata || in_wstrb != exp_wstrb) {
                        std::cerr << "FAIL: " << name << " M1/L2A W lane mismatch got data=0x" << std::hex << in_wdata
                                  << " strb=0x" << int(in_wstrb) << " exp data=0x" << exp_wdata
                                  << " strb=0x" << int(exp_wstrb) << std::dec << "\n";
                        return false;
                    }
                    // Independent master-driven golden memory update
                    write64_to(golden0, golden1, static_cast<uint64_t>(obs->m1w->addr), exp_wdata, exp_wstrb);
                }
            }
            uint64_t commit_wdata = (inject_corrupt && wr_commits >= 50) ? (in_wdata ^ 0x0101010101010101ULL) : in_wdata;
            write64_to(mem0, mem1, w_addr, commit_wdata, in_wstrb);
            if (in_wlast || w_rem == 0) {
                if (!in_wlast || w_rem != 0) {
                    std::cerr << "FAIL: " << name << " wlast/wrem mismatch\n";
                    return false;
                }
                w_active = false;
                b_pending = true;
                ++wr_commits;
            } else {
                w_addr = next_beat_addr(w_addr, w_size, w_burst, w_len);
                --w_rem;
            }
        }

        if (r_valid && rready) {
            r_valid = false;
            if (r_rem == 0) {
                r_active = false;
            } else {
                r_addr = next_beat_addr(r_addr, r_size, r_burst, r_len);
                --r_rem;
                r_data = read64(r_addr);
                uint64_t exp_data = r_data;
                uint64_t exp_addr = r_addr;
                if (obs) {
                    g_r_addr = next_beat_addr(g_r_addr, g_r_size, g_r_burst, g_r_len);
                    exp_addr = g_r_addr;
                    exp_data = read64_golden(g_r_addr);
                }
                rs_out = {true, static_cast<uint8_t>((r_id >> 1) & 1u), r_id, exp_addr, exp_data, r_rem == 0};
                ++rd_beats;
                if (!rng.chance(sp.r_delay_pct)) r_valid = true;
            }
        } else if (r_active && !r_valid) {
            if (!rng.chance(sp.r_delay_pct)) r_valid = true;
        }

        if (!r_active && arvalid && cur_arready) {
            if (!in_range(in_araddr)) {
                std::cerr << "FAIL: " << name << " AR out of range: 0x" << std::hex << in_araddr << std::dec << "\n";
                return false;
            }
            uint64_t exp_addr = in_araddr;
            if (obs) {
                uint8_t owner = (in_arid >> 1) & 1u;
                if (owner == 0) {
                    if (!obs->m0r || !obs->m0r->active || obs->m0r->unmapped ||
                        in_arid != (obs->m0r->id & 1u) || in_araddr != obs->m0r->addr ||
                        in_arlen != obs->m0r->len || in_arsize != obs->m0r->size ||
                        in_arburst != obs->m0r->burst) {
                        std::cerr << "FAIL: " << name << " M0 AR mismatch got addr=0x" << std::hex << in_araddr
                                  << " id=" << std::dec << int(in_arid) << " len=" << int(in_arlen)
                                  << " size=" << int(in_arsize) << " burst=" << int(in_arburst) << "\n";
                        return false;
                    }
                    g_r_addr = obs->m0r->addr;
                    g_r_size = obs->m0r->size;
                    g_r_burst = obs->m0r->burst;
                    g_r_len = obs->m0r->len;
                    exp_addr = g_r_addr;
                } else {
                    if (!allow_bridge_m1 || !obs->m1r || !obs->m1r->active || obs->m1r->unmapped ||
                        in_arid != 2u || in_araddr != static_cast<uint64_t>(obs->m1r->addr) ||
                        in_arlen != 0u || in_arsize != 2u || in_arburst != 1u) {
                        std::cerr << "FAIL: " << name << " M1/L2A AR mismatch got addr=0x" << std::hex << in_araddr
                                  << " id=" << std::dec << int(in_arid) << " len=" << int(in_arlen)
                                  << " size=" << int(in_arsize) << " burst=" << int(in_arburst) << "\n";
                        return false;
                    }
                    g_r_addr = static_cast<uint64_t>(obs->m1r->addr);
                    g_r_size = 2u;
                    g_r_burst = 1u;
                    g_r_len = 0u;
                    exp_addr = g_r_addr;
                }
            }
            r_active = true;
            r_id = in_arid;
            r_addr = in_araddr;
            r_len = r_rem = in_arlen;
            r_size = in_arsize;
            r_burst = in_arburst;
            r_data = read64(r_addr);
            uint64_t exp_data = obs ? read64_golden(exp_addr) : r_data;
            rs_out = {true, static_cast<uint8_t>((r_id >> 1) & 1u), r_id, exp_addr, exp_data, r_rem == 0};
            ++rd_beats;
            r_valid = !rng.chance(sp.r_delay_pct);
        }
        return true;
    }
};

struct Harness {
    VDitDahSocBusStressTop dut;
    AxiLiteSlave xsram{"xsram", 0x00000000u, 0x00020000u, 4096};
    AxiLiteSlave xclint{"xclint", 0x02000000u, 0x00010000u, 4096};
    Axi4Slave smem{"smem", false, 0x80000000ULL, 0x00100000ULL, 4096, 0x00010000ULL, 0x00010000ULL, 4096};
    Axi4Slave suart{"suart", true, 0x10000000ULL, 0x00001000ULL, 4096};
    Axi4Slave splic{"splic", false, 0x0C000000ULL, 0x04000000ULL, 4096};
    Axi4Slave sstress{"sstress", false, 0x10010000ULL, 0x00001000ULL, 4096};
    Axi4Slave sub{"subridge", false, 0x10020000ULL, 0x00001000ULL, 4096};

    XorShift64 rng{0x20261216CAFEBEEFULL};
    StallProfile sp{0, 0, 0, 0, 0, 0, 0};
    uint64_t total_cycles = 0;

    // Linearization read-expectation queues for M0 (64b) and M1 (32b)
    std::vector<uint64_t> m0_exp_rbeats;
    std::vector<uint32_t> m1_exp_rbeats;

    void clear_masters() {
        dut.m0_aw_valid = 0; dut.m0_aw_id = 0; dut.m0_aw_addr = 0; dut.m0_aw_len = 0; dut.m0_aw_size = 3; dut.m0_aw_burst = 1;
        dut.m0_w_valid = 0;  dut.m0_w_data = 0; dut.m0_w_strb = 0; dut.m0_w_last = 0;
        dut.m0_b_ready = 1;
        dut.m0_ar_valid = 0; dut.m0_ar_id = 0; dut.m0_ar_addr = 0; dut.m0_ar_len = 0; dut.m0_ar_size = 3; dut.m0_ar_burst = 1;
        dut.m0_r_ready = 1;

        dut.m1_aw_valid = 0; dut.m1_aw_addr = 0; dut.m1_aw_prot = 0;
        dut.m1_w_valid = 0;  dut.m1_w_data = 0;  dut.m1_w_strb = 0;
        dut.m1_b_ready = 1;
        dut.m1_ar_valid = 0; dut.m1_ar_addr = 0; dut.m1_ar_prot = 0;
        dut.m1_r_ready = 1;
    }

    void reset_all() {
        xsram.reset(); xclint.reset();
        smem.reset(); suart.reset(); splic.reset(); sstress.reset(); sub.reset();
        m0_exp_rbeats.clear();
        m1_exp_rbeats.clear();
        clear_masters();
        dut.clock = 0;
        dut.reset = 1;
        StallProfile zero_sp{0, 0, 0, 0, 0, 0, 0};
        StallProfile saved = sp;
        sp = zero_sp;
        for (int i = 0; i < 4; ++i) {
            drive_slaves();
            dut.clock = 0; dut.eval();
            dut.clock = 1; dut.eval();
            ++total_cycles;
        }
        dut.reset = 0;
        dut.clock = 0;
        drive_slaves();
        dut.eval();
        sp = saved;
    }

    void drive_slaves() {
        xsram.prep_drive(rng, sp, dut.xsram_aw_ready, dut.xsram_w_ready, dut.xsram_b_valid, dut.xsram_b_resp,
                         dut.xsram_ar_ready, dut.xsram_r_valid, dut.xsram_r_data, dut.xsram_r_resp);
        xclint.prep_drive(rng, sp, dut.xclint_aw_ready, dut.xclint_w_ready, dut.xclint_b_valid, dut.xclint_b_resp,
                          dut.xclint_ar_ready, dut.xclint_r_valid, dut.xclint_r_data, dut.xclint_r_resp);
        smem.prep_drive(rng, sp, dut.smem_aw_ready, dut.smem_w_ready, dut.smem_b_valid, dut.smem_b_id, dut.smem_b_resp,
                        dut.smem_ar_ready, dut.smem_r_valid, dut.smem_r_id, dut.smem_r_data, dut.smem_r_resp, dut.smem_r_last);
        suart.prep_drive(rng, sp, dut.suart_aw_ready, dut.suart_w_ready, dut.suart_b_valid, dut.suart_b_id, dut.suart_b_resp,
                         dut.suart_ar_ready, dut.suart_r_valid, dut.suart_r_id, dut.suart_r_data, dut.suart_r_resp, dut.suart_r_last);
        splic.prep_drive(rng, sp, dut.splic_aw_ready, dut.splic_w_ready, dut.splic_b_valid, dut.splic_b_id, dut.splic_b_resp,
                         dut.splic_ar_ready, dut.splic_r_valid, dut.splic_r_id, dut.splic_r_data, dut.splic_r_resp, dut.splic_r_last);
        sstress.prep_drive(rng, sp, dut.sstress_aw_ready, dut.sstress_w_ready, dut.sstress_b_valid, dut.sstress_b_id, dut.sstress_b_resp,
                           dut.sstress_ar_ready, dut.sstress_r_valid, dut.sstress_r_id, dut.sstress_r_data, dut.sstress_r_resp, dut.sstress_r_last);
        sub.prep_drive(rng, sp, dut.sub_aw_ready, dut.sub_w_ready, dut.sub_b_valid, dut.sub_b_id, dut.sub_b_resp,
                       dut.sub_ar_ready, dut.sub_r_valid, dut.sub_r_id, dut.sub_r_data, dut.sub_r_resp, dut.sub_r_last);
    }

    // Blocking single M0 write (used for TLC trace replay and directed cross-master checks)
    bool do_m0_write(uint64_t addr, uint8_t id, uint64_t data, uint8_t strb, uint8_t size,
                     bool w_before_aw, uint8_t exp_resp) {
        bool aw_done = false, w_done = false;
        int delay = w_before_aw ? 3 : 0;
        for (int cyc = 0; cyc < 500; ++cyc) {
            dut.m0_aw_valid = (!aw_done && (!w_before_aw || cyc >= delay)) ? 1 : 0;
            dut.m0_aw_id    = id & 1u;
            dut.m0_aw_addr  = addr;
            dut.m0_aw_len   = 0;
            dut.m0_aw_size  = size;
            dut.m0_aw_burst = 1;
            dut.m0_w_valid  = !w_done ? 1 : 0;
            dut.m0_w_data   = data;
            dut.m0_w_strb   = strb;
            dut.m0_w_last   = 1;
            dut.m0_b_ready  = rng.chance(sp.m_bready_stall_pct) ? 0 : 1;

            // Evaluate combinational ready before edge
            drive_slaves();
            dut.clock = 0;
            dut.eval();
            bool aw_f = dut.m0_aw_valid && dut.m0_aw_ready;
            bool w_f  = dut.m0_w_valid && dut.m0_w_ready;
            bool b_f  = dut.m0_b_valid && dut.m0_b_ready;
            uint8_t got_bid = dut.m0_b_id;
            uint8_t got_bresp = dut.m0_b_resp;
            if (!step_cycle_post_eval_zero()) return false;
            if (aw_f) aw_done = true;
            if (w_f)  w_done = true;
            if (b_f) {
                dut.m0_aw_valid = 0; dut.m0_w_valid = 0;
                if (!aw_done || !w_done) {
                    std::cerr << "FAIL: M0 B arrived before AW+W handshake completed\n";
                    return false;
                }
                if (got_bid != (id & 1u) || got_bresp != exp_resp) {
                    std::cerr << "FAIL: M0 write resp/id mismatch got id=" << int(got_bid)
                              << " resp=" << int(got_bresp) << " exp id=" << int(id & 1u)
                              << " resp=" << int(exp_resp) << "\n";
                    return false;
                }
                return true;
            }
        }
        std::cerr << "FAIL: M0 write timeout\n";
        return false;
    }

    bool step_cycle_post_eval_zero(const MasterObs* obs = nullptr) {
        // Assumes drive_slaves() and clock=0, eval() already called
        uint32_t lite_rd = 0;
        bool lite_rd_ok = false;
        if (!xsram.on_posedge(rng, sp, obs, dut.xsram_aw_valid, dut.xsram_aw_addr, dut.xsram_w_valid, dut.xsram_w_data, dut.xsram_w_strb,
                              dut.xsram_b_ready, dut.xsram_ar_valid, dut.xsram_ar_addr, dut.xsram_r_ready, lite_rd, lite_rd_ok)) return false;
        if (lite_rd_ok) m1_exp_rbeats.push_back(lite_rd);
        if (!xclint.on_posedge(rng, sp, obs, dut.xclint_aw_valid, dut.xclint_aw_addr, dut.xclint_w_valid, dut.xclint_w_data, dut.xclint_w_strb,
                               dut.xclint_b_ready, dut.xclint_ar_valid, dut.xclint_ar_addr, dut.xclint_r_ready, lite_rd, lite_rd_ok)) return false;
        if (lite_rd_ok) m1_exp_rbeats.push_back(lite_rd);
        Axi4Slave::ReadSample rs[5];
        if (!smem.on_posedge(rng, sp, obs, dut.smem_aw_valid, dut.smem_aw_id, dut.smem_aw_addr, dut.smem_aw_len, dut.smem_aw_size, dut.smem_aw_burst,
                             dut.smem_w_valid, dut.smem_w_data, dut.smem_w_strb, dut.smem_w_last, dut.smem_b_ready,
                             dut.smem_ar_valid, dut.smem_ar_id, dut.smem_ar_addr, dut.smem_ar_len, dut.smem_ar_size, dut.smem_ar_burst,
                             dut.smem_r_ready, rs[0])) return false;
        if (!suart.on_posedge(rng, sp, obs, dut.suart_aw_valid, dut.suart_aw_id, dut.suart_aw_addr, dut.suart_aw_len, dut.suart_aw_size, dut.suart_aw_burst,
                              dut.suart_w_valid, dut.suart_w_data, dut.suart_w_strb, dut.suart_w_last, dut.suart_b_ready,
                              dut.suart_ar_valid, dut.suart_ar_id, dut.suart_ar_addr, dut.suart_ar_len, dut.suart_ar_size, dut.suart_ar_burst,
                              dut.suart_r_ready, rs[1])) return false;
        if (!splic.on_posedge(rng, sp, obs, dut.splic_aw_valid, dut.splic_aw_id, dut.splic_aw_addr, dut.splic_aw_len, dut.splic_aw_size, dut.splic_aw_burst,
                              dut.splic_w_valid, dut.splic_w_data, dut.splic_w_strb, dut.splic_w_last, dut.splic_b_ready,
                              dut.splic_ar_valid, dut.splic_ar_id, dut.splic_ar_addr, dut.splic_ar_len, dut.splic_ar_size, dut.splic_ar_burst,
                              dut.splic_r_ready, rs[2])) return false;
        if (!sstress.on_posedge(rng, sp, obs, dut.sstress_aw_valid, dut.sstress_aw_id, dut.sstress_aw_addr, dut.sstress_aw_len, dut.sstress_aw_size, dut.sstress_aw_burst,
                                dut.sstress_w_valid, dut.sstress_w_data, dut.sstress_w_strb, dut.sstress_w_last, dut.sstress_b_ready,
                                dut.sstress_ar_valid, dut.sstress_ar_id, dut.sstress_ar_addr, dut.sstress_ar_len, dut.sstress_ar_size, dut.sstress_ar_burst,
                                dut.sstress_r_ready, rs[3])) return false;
        if (!sub.on_posedge(rng, sp, obs, dut.sub_aw_valid, dut.sub_aw_id, dut.sub_aw_addr, dut.sub_aw_len, dut.sub_aw_size, dut.sub_aw_burst,
                            dut.sub_w_valid, dut.sub_w_data, dut.sub_w_strb, dut.sub_w_last, dut.sub_b_ready,
                            dut.sub_ar_valid, dut.sub_ar_id, dut.sub_ar_addr, dut.sub_ar_len, dut.sub_ar_size, dut.sub_ar_burst,
                            dut.sub_r_ready, rs[4])) return false;
        for (int i = 0; i < 5; ++i) {
            if (rs[i].valid) {
                if (rs[i].owner == 0) {
                    m0_exp_rbeats.push_back(rs[i].exp_data);
                } else {
                    bool hi = ((rs[i].exp_addr >> 2) & 1ULL) != 0ULL;
                    uint32_t lane = hi ? static_cast<uint32_t>(rs[i].exp_data >> 32)
                                       : static_cast<uint32_t>(rs[i].exp_data & 0xFFFFFFFFULL);
                    m1_exp_rbeats.push_back(lane);
                }
            }
        }
        dut.clock = 1;
        dut.eval();
        ++total_cycles;
        return !Verilated::gotFinish();
    }

    bool do_m0_read(uint64_t addr, uint8_t id, uint8_t exp_resp, uint64_t exp_data) {
        bool ar_done = false;
        for (int cyc = 0; cyc < 500; ++cyc) {
            dut.m0_ar_valid = !ar_done ? 1 : 0;
            dut.m0_ar_id    = id & 1u;
            dut.m0_ar_addr  = addr;
            dut.m0_ar_len   = 0;
            dut.m0_ar_size  = 3;
            dut.m0_ar_burst = 1;
            dut.m0_r_ready  = rng.chance(sp.m_rready_stall_pct) ? 0 : 1;

            drive_slaves();
            dut.clock = 0;
            dut.eval();
            bool ar_f = dut.m0_ar_valid && dut.m0_ar_ready;
            bool r_f  = dut.m0_r_valid && dut.m0_r_ready;
            uint8_t got_rid = dut.m0_r_id;
            uint8_t got_rresp = dut.m0_r_resp;
            uint64_t got_rdata = dut.m0_r_data;
            uint8_t got_rlast = dut.m0_r_last;
            if (!step_cycle_post_eval_zero()) return false;
            if (ar_f) ar_done = true;
            if (r_f) {
                dut.m0_ar_valid = 0;
                if (!ar_done) {
                    std::cerr << "FAIL: M0 R arrived before AR handshake completed\n";
                    return false;
                }
                if (!m0_exp_rbeats.empty()) m0_exp_rbeats.erase(m0_exp_rbeats.begin());
                if (got_rid != (id & 1u) || got_rresp != exp_resp || got_rlast != 1 || got_rdata != exp_data) {
                    std::cerr << "FAIL: M0 read mismatch addr=0x" << std::hex << addr
                              << " got id=" << int(got_rid) << " resp=" << int(got_rresp)
                              << " data=0x" << got_rdata << " exp data=0x" << exp_data
                              << " resp=" << int(exp_resp) << std::dec << "\n";
                    return false;
                }
                return true;
            }
        }
        std::cerr << "FAIL: M0 read timeout\n";
        return false;
    }

    bool do_m1_write(uint32_t addr, uint32_t data, uint8_t strb, bool w_before_aw, uint8_t exp_resp) {
        bool aw_done = false, w_done = false;
        int delay = w_before_aw ? 3 : 0;
        for (int cyc = 0; cyc < 500; ++cyc) {
            dut.m1_aw_valid = (!aw_done && (!w_before_aw || cyc >= delay)) ? 1 : 0;
            dut.m1_aw_addr  = addr;
            dut.m1_aw_prot  = 0;
            dut.m1_w_valid  = !w_done ? 1 : 0;
            dut.m1_w_data   = data;
            dut.m1_w_strb   = strb & 0xFu;
            dut.m1_b_ready  = rng.chance(sp.m_bready_stall_pct) ? 0 : 1;

            drive_slaves();
            dut.clock = 0;
            dut.eval();
            bool aw_f = dut.m1_aw_valid && dut.m1_aw_ready;
            bool w_f  = dut.m1_w_valid && dut.m1_w_ready;
            bool b_f  = dut.m1_b_valid && dut.m1_b_ready;
            uint8_t got_bresp = dut.m1_b_resp;
            if (!step_cycle_post_eval_zero()) return false;
            if (aw_f) aw_done = true;
            if (w_f)  w_done = true;
            if (b_f) {
                dut.m1_aw_valid = 0; dut.m1_w_valid = 0;
                if (!aw_done || !w_done) {
                    std::cerr << "FAIL: M1 B arrived before AW+W handshake completed\n";
                    return false;
                }
                if (got_bresp != exp_resp) {
                    std::cerr << "FAIL: M1 write resp mismatch addr=0x" << std::hex << addr
                              << " got=" << int(got_bresp) << " exp=" << int(exp_resp) << std::dec << "\n";
                    return false;
                }
                return true;
            }
        }
        std::cerr << "FAIL: M1 write timeout\n";
        return false;
    }

    bool do_m1_read(uint32_t addr, uint8_t exp_resp, uint32_t exp_data) {
        bool ar_done = false;
        for (int cyc = 0; cyc < 500; ++cyc) {
            dut.m1_ar_valid = !ar_done ? 1 : 0;
            dut.m1_ar_addr  = addr;
            dut.m1_ar_prot  = 0;
            dut.m1_r_ready  = rng.chance(sp.m_rready_stall_pct) ? 0 : 1;

            drive_slaves();
            dut.clock = 0;
            dut.eval();
            bool ar_f = dut.m1_ar_valid && dut.m1_ar_ready;
            bool r_f  = dut.m1_r_valid && dut.m1_r_ready;
            uint8_t got_rresp = dut.m1_r_resp;
            uint32_t got_rdata = dut.m1_r_data;
            if (!step_cycle_post_eval_zero()) return false;
            if (ar_f) ar_done = true;
            if (r_f) {
                dut.m1_ar_valid = 0;
                if (!ar_done) {
                    std::cerr << "FAIL: M1 R arrived before AR handshake completed\n";
                    return false;
                }
                if (!m1_exp_rbeats.empty()) m1_exp_rbeats.erase(m1_exp_rbeats.begin());
                if (got_rresp != exp_resp || got_rdata != exp_data) {
                    std::cerr << "FAIL: M1 read mismatch addr=0x" << std::hex << addr
                              << " got resp=" << int(got_rresp) << " data=0x" << got_rdata
                              << " exp resp=" << int(exp_resp) << " data=0x" << exp_data << std::dec << "\n";
                    return false;
                }
                return true;
            }
        }
        std::cerr << "FAIL: M1 read timeout\n";
        return false;
    }
};

// Map abstract TLA+ lane value {0, 1} to concrete 32-bit pattern (0 stays 0 to match reset storage)
static uint32_t lane_val(int v, bool hi) {
    if (v == 0) return 0x00000000u;
    return hi ? 0xDEAD5A3Cu : 0xCAFE96E1u;
}

static uint64_t map_m0_addr(const std::string& a) {
    if (a == "SHARED_LO" || a == "SHARED_BOTH") return 0x10000000ULL;
    if (a == "SHARED_HI") return 0x10000004ULL;
    if (a == "MEM")       return 0x80000000ULL;
    return 0x40000000ULL; // UNMAPPED
}

static uint32_t map_m1_addr(const std::string& a) {
    if (a == "LOCAL")     return 0x00000000u;
    if (a == "SHARED_LO") return 0x10000000u;
    if (a == "SHARED_HI") return 0x10000004u;
    return 0x40000000u; // UNMAPPED
}

// Replay extracted TLC traces formatted as simple line-oriented records:
//   TRACE <name>
//   EV <master> <op> <addr> <id> <wlo_or_wdata> <whi> <w_before_aw> <exp_resp> <exp_lo_or_data> <exp_hi>
//   FINAL <sharedLo> <sharedHi> <distLo> <distHi> <local>
static bool run_tlc_replay(Harness& h, const std::string& path, uint64_t& out_traces, uint64_t& out_events) {
    std::ifstream ifs(path);
    if (!ifs) {
        std::cerr << "FAIL: unable to open TLC replay file: " << path << "\n";
        return false;
    }
    h.sp = StallProfile{35, 35, 30, 35, 30, 30, 30};
    std::string line;
    out_traces = 0;
    out_events = 0;
    while (std::getline(ifs, line)) {
        if (line.empty()) continue;
        std::istringstream iss(line);
        std::string tag;
        iss >> tag;
        if (tag == "TRACE") {
            std::string tname;
            if (!(iss >> tname)) {
                std::cerr << "FAIL: malformed TRACE record\n";
                return false;
            }
            h.reset_all();
            ++out_traces;
        } else if (tag == "EV") {
            std::string master, op, addr, exp_resp_s;
            int id = 0, v0 = 0, v1 = 0, wba = 0, e0 = 0, e1 = 0;
            if (!(iss >> master >> op >> addr >> id >> v0 >> v1 >> wba >> exp_resp_s >> e0 >> e1)) {
                std::cerr << "FAIL: malformed EV record: " << line << "\n";
                return false;
            }
            if (exp_resp_s != "OKAY" && exp_resp_s != "DECERR") {
                std::cerr << "FAIL: unknown expResp in EV record: " << exp_resp_s << "\n";
                return false;
            }
            uint8_t exp_resp = (exp_resp_s == "DECERR") ? 3u : 0u;
            if (master == "M0" && op == "WR") {
                uint64_t a = map_m0_addr(addr);
                uint64_t data = (static_cast<uint64_t>(lane_val(v1, true)) << 32) | lane_val(v0, false);
                uint8_t strb = (addr == "SHARED_LO") ? 0x0Fu : ((addr == "SHARED_HI") ? 0xF0u : 0xFFu);
                uint8_t size = (addr == "SHARED_LO" || addr == "SHARED_HI") ? 2u : 3u;
                if (!h.do_m0_write(a, static_cast<uint8_t>(id), data, strb, size, (out_events & 1u) != 0, exp_resp))
                    return false;
            } else if (master == "M0" && op == "RD") {
                uint64_t a = map_m0_addr(addr);
                uint64_t exp = (exp_resp == 3u) ? 0ULL
                               : ((static_cast<uint64_t>(lane_val(e1, true)) << 32) | lane_val(e0, false));
                if (!h.do_m0_read(a, static_cast<uint8_t>(id), exp_resp, exp)) return false;
            } else if (master == "M1" && op == "WR") {
                uint32_t a = map_m1_addr(addr);
                bool hi = (addr == "SHARED_HI");
                if (!h.do_m1_write(a, lane_val(v0, hi), 0xFu, wba != 0, exp_resp)) return false;
            } else if (master == "M1" && op == "RD") {
                uint32_t a = map_m1_addr(addr);
                bool hi = (addr == "SHARED_HI");
                uint32_t exp = (exp_resp == 3u) ? 0u : lane_val(e0, hi);
                if (!h.do_m1_read(a, exp_resp, exp)) return false;
            } else {
                std::cerr << "FAIL: unrecognized master/op in EV record: " << master << " " << op << "\n";
                return false;
            }
            ++out_events;
        } else if (tag == "FINAL") {
            int sLo = 0, sHi = 0, dLo = 0, dHi = 0, loc = 0;
            if (!(iss >> sLo >> sHi >> dLo >> dHi >> loc)) {
                std::cerr << "FAIL: malformed FINAL record: " << line << "\n";
                return false;
            }
            uint64_t got_shared = h.suart.read64(0x10000000ULL);
            uint64_t exp_shared = (static_cast<uint64_t>(lane_val(sHi, true)) << 32) | lane_val(sLo, false);
            uint64_t got_dist   = h.smem.read64(0x80000000ULL);
            uint64_t exp_dist   = (static_cast<uint64_t>(lane_val(dHi, true)) << 32) | lane_val(dLo, false);
            uint32_t got_local  = h.xsram.read32(0x00000000u);
            uint32_t exp_local  = lane_val(loc, false);
            if (got_shared != exp_shared || got_dist != exp_dist || got_local != exp_local) {
                std::cerr << "FAIL: TLC trace final memory mismatch\n"
                          << std::hex
                          << "  shared: got=0x" << got_shared << " exp=0x" << exp_shared << "\n"
                          << "  dist:   got=0x" << got_dist   << " exp=0x" << exp_dist   << "\n"
                          << "  local:  got=0x" << got_local  << " exp=0x" << exp_local  << std::dec << "\n";
                return false;
            }
        } else {
            std::cerr << "FAIL: unrecognized TLC replay record tag: " << tag << "\n";
            return false;
        }
    }
    if (out_traces == 0 || out_events == 0) {
        std::cerr << "FAIL: TLC replay file contained no traces or events\n";
        return false;
    }
    return true;
}

// Directed cross-master 32b<->64b narrow/wide lane coherence check
static bool run_directed_lane_coherence(Harness& h) {
    h.reset_all();
    h.sp = StallProfile{40, 40, 30, 40, 30, 30, 30};
    for (uint32_t off = 0; off < 64; off += 8) {
        uint32_t lo = 0x11223344u ^ (off * 0x01010101u);
        uint32_t hi = 0xAABBCCDDu ^ (off * 0x10203040u);
        // M1 writes low & high 32-bit halves with W-before-AW; M0 reads 64-bit combined word
        if (!h.do_m1_write(0x10000000u + off, lo, 0xFu, true, 0)) return false;
        if (!h.do_m1_write(0x10000004u + off, hi, 0xFu, false, 0)) return false;
        uint64_t exp64 = (static_cast<uint64_t>(hi) << 32) | lo;
        if (!h.do_m0_read(0x10000000ULL + off, static_cast<uint8_t>((off >> 3) & 1u), 0, exp64)) return false;

        // M1 partial byte-strobe update on high lane byte 1 and low lane byte 2
        if (!h.do_m1_write(0x10000004u + off, 0x0000EE00u, 0x2u, true, 0)) return false;
        if (!h.do_m1_write(0x10000000u + off, 0x00550000u, 0x4u, true, 0)) return false;
        uint32_t exp_lo = (lo & 0xFF00FFFFu) | 0x00550000u;
        uint32_t exp_hi = (hi & 0xFFFF00FFu) | 0x0000EE00u;
        uint64_t exp64_2 = (static_cast<uint64_t>(exp_hi) << 32) | exp_lo;
        if (!h.do_m0_read(0x10000000ULL + off, 1u, 0, exp64_2)) return false;

        // M0 writes 64-bit word with W-before-AW; M1 reads back both 32-bit halves
        uint64_t w64 = 0xF0E1D2C3B4A59687ULL ^ (static_cast<uint64_t>(off) << 24);
        if (!h.do_m0_write(0x10000000ULL + off, 0u, w64, 0xFFu, 3u, true, 0)) return false;
        if (!h.do_m1_read(0x10000000u + off, 0, static_cast<uint32_t>(w64 & 0xFFFFFFFFULL))) return false;
        if (!h.do_m1_read(0x10000004u + off, 0, static_cast<uint32_t>(w64 >> 32))) return false;
    }
    return true;
}

// Concurrent single-cycle multi-master torture (4 independent master channels active in parallel!)
static uint64_t pick_m0_addr(XorShift64& rng, bool& unmapped) {
    uint64_t r = rng.next() % 100ULL;
    unmapped = false;
    if (r < 34) return 0x10000000ULL + ((rng.next() & 0x1Fu) << 3) + ((rng.next() & 1ULL) ? 4ULL : 0ULL); // shared uart
    if (r < 54) return 0x80000000ULL + ((rng.next() & 0x3Fu) << 3); // mem ram
    if (r < 62) return 0x00010000ULL + ((rng.next() & 0x3Fu) << 3); // mem bootrom
    if (r < 72) return 0x0C000000ULL + ((rng.next() & 0x3Fu) << 3); // plic
    if (r < 80) return 0x10010000ULL + ((rng.next() & 0x3Fu) << 3); // stress
    if (r < 88) return 0x10020000ULL + ((rng.next() & 0x3Fu) << 3); // ubridge
    unmapped = true;
    static const uint64_t kUnmapped[4] = {0x40000000ULL, 0x20000000ULL, 0x10030000ULL, 0x00000000ULL};
    return kUnmapped[rng.next() & 3ULL] + ((rng.next() & 0xFu) << 3);
}

static uint32_t pick_m1_addr(XorShift64& rng, bool& unmapped, bool& is_bridge) {
    uint64_t r = rng.next() % 100ULL;
    uint32_t sub_byte = rng.chance(25) ? static_cast<uint32_t>(rng.next() & 3u) : 0u;
    unmapped = false;
    is_bridge = false;
    if (r < 52) {
        is_bridge = true;
        return 0x10000000u + static_cast<uint32_t>((rng.next() & 0x3Fu) << 2) + sub_byte;
    }
    if (r < 72) return 0x00000000u + static_cast<uint32_t>((rng.next() & 0x3Fu) << 2) + sub_byte;
    if (r < 86) return 0x02000000u + static_cast<uint32_t>((rng.next() & 0x3Fu) << 2) + sub_byte;
    unmapped = true;
    static const uint32_t kUnmapped[4] = {0x30000000u, 0x80000000u, 0x0C000000u, 0x10010000u};
    return kUnmapped[rng.next() & 3ULL] + static_cast<uint32_t>((rng.next() & 0xFu) << 2) + sub_byte;
}

static bool run_multimaster_torture(Harness& h, uint64_t target_txns, bool inject_corrupt) {
    h.reset_all();
    h.suart.inject_corrupt = inject_corrupt;
    static const StallProfile kRegimes[4] = {
        { 0,  0,  0,  0,  0,  0,  0}, // full-speed back-to-back
        {45, 45, 35, 45, 35, 35, 35}, // balanced adversarial random stalls
        {75, 75, 55, 15, 15, 60, 15}, // write-heavy stall vs fast reads
        {15, 15, 15, 75, 55, 15, 60}, // read-heavy stall vs fast writes
    };

    M0WrDriver m0w;
    M0RdDriver m0r;
    M1WrDriver m1w;
    M1RdDriver m1r;
    MasterObs obs{&m0w, &m0r, &m1w, &m1r};

    const uint64_t per_chan = target_txns / 4ULL;
    uint64_t done = 0;

    while (m0w.completed < per_chan || m0r.completed < per_chan ||
           m1w.completed < per_chan || m1r.completed < per_chan) {
        done = m0w.completed + m0r.completed + m1w.completed + m1r.completed;
        h.sp = kRegimes[(done / 2500ULL) & 3ULL];

        // Spawn new transactions whenever a master channel is idle and below quota
        if (!m0w.active && m0w.completed < per_chan) {
            m0w.active = true; m0w.aw_done = false; m0w.w_done = false; m0w.wait_cycles = 0;
            m0w.addr = pick_m0_addr(h.rng, m0w.unmapped);
            m0w.id = static_cast<uint8_t>(h.rng.next() & 1ULL);
            bool narrow = (m0w.addr & 4ULL) != 0ULL;
            uint8_t lane_mask = 0xFFu;
            if (narrow) {
                m0w.size = static_cast<uint8_t>(h.rng.next() % 3ULL); // 1B/2B/4B narrow
                uint32_t nbytes = 1u << m0w.size;
                uint32_t lane_off = static_cast<uint32_t>(m0w.addr & 7ULL) & ~(nbytes - 1u);
                m0w.addr = (m0w.addr & ~7ULL) | lane_off;
                lane_mask = static_cast<uint8_t>(((1u << nbytes) - 1u) << lane_off);
                m0w.len = 0u;
                m0w.burst = 1u;
            } else {
                m0w.addr &= ~7ULL; // align 8-byte transfers (required for WRAP per AXI4 A3.4.1)
                m0w.size = 3u;
                bool do_burst = (h.rng.next() % 100ULL) < 40ULL;
                if (do_burst) {
                    int bkind = static_cast<int>(h.rng.next() % 3ULL); // 0=FIXED, 1=INCR, 2=WRAP
                    m0w.burst = static_cast<uint8_t>(bkind);
                    if (bkind == 2) {
                        static const uint8_t kWrapLens[3] = {1u, 3u, 7u};
                        m0w.len = kWrapLens[h.rng.next() % 3ULL];
                    } else {
                        m0w.len = static_cast<uint8_t>(1u + (h.rng.next() & 7ULL));
                    }
                } else {
                    m0w.len = 0u;
                    m0w.burst = 1u;
                }
            }
            m0w.w_beat = 0;
            m0w.data.resize(m0w.len + 1u);
            m0w.strb.resize(m0w.len + 1u);
            for (size_t i = 0; i <= m0w.len; ++i) {
                m0w.data[i] = h.rng.next();
                m0w.strb[i] = static_cast<uint8_t>(h.rng.next() & lane_mask);
            }
            int mode = static_cast<int>(h.rng.next() % 3ULL);
            m0w.aw_delay = (mode == 1) ? static_cast<int>(1 + (h.rng.next() & 3ULL)) : 0; // W-before-AW
            m0w.w_delay  = (mode == 2) ? static_cast<int>(1 + (h.rng.next() & 3ULL)) : 0; // AW-before-W
            if (mode == 1) ++m0w.w_before_aw_cnt;
        }
        if (!m0r.active && m0r.completed < per_chan) {
            m0r.active = true; m0r.ar_done = false; m0r.wait_cycles = 0;
            m0r.addr = pick_m0_addr(h.rng, m0r.unmapped) & ~7ULL; // 8-byte aligned for size=3 / WRAP
            m0r.id = static_cast<uint8_t>(h.rng.next() & 1ULL);
            m0r.size = 3u;
            bool do_rburst = (h.rng.next() % 100ULL) < 40ULL;
            if (do_rburst) {
                int bkind = static_cast<int>(h.rng.next() % 3ULL);
                m0r.burst = static_cast<uint8_t>(bkind);
                if (bkind == 2) {
                    static const uint8_t kWrapLens[3] = {1u, 3u, 7u};
                    m0r.len = kWrapLens[h.rng.next() % 3ULL];
                } else {
                    m0r.len = static_cast<uint8_t>(1u + (h.rng.next() & 7ULL));
                }
            } else {
                m0r.len = 0u;
                m0r.burst = 1u;
            }
            m0r.r_beat = 0;
        }
        if (!m1w.active && m1w.completed < per_chan) {
            bool is_br = false;
            m1w.active = true; m1w.aw_done = false; m1w.w_done = false; m1w.wait_cycles = 0;
            m1w.addr = pick_m1_addr(h.rng, m1w.unmapped, is_br);
            m1w.data = static_cast<uint32_t>(h.rng.next());
            m1w.strb = static_cast<uint8_t>(h.rng.next() & 0xFu);
            int mode = static_cast<int>(h.rng.next() % 3ULL);
            m1w.aw_delay = (mode == 1) ? static_cast<int>(1 + (h.rng.next() & 3ULL)) : 0; // W-before-AW
            m1w.w_delay  = (mode == 2) ? static_cast<int>(1 + (h.rng.next() & 3ULL)) : 0; // AW-before-W
            if (mode == 1) ++m1w.w_before_aw_cnt;
        }
        if (!m1r.active && m1r.completed < per_chan) {
            bool is_br = false;
            m1r.active = true; m1r.ar_done = false; m1r.wait_cycles = 0;
            m1r.addr = pick_m1_addr(h.rng, m1r.unmapped, is_br);
        }

        // Drive master channels (maintaining strict AXI stability once valid is raised)
        h.dut.m0_aw_valid = (m0w.active && !m0w.aw_done && m0w.aw_delay == 0) ? 1 : 0;
        h.dut.m0_aw_id    = m0w.id;
        h.dut.m0_aw_addr  = m0w.addr;
        h.dut.m0_aw_len   = m0w.len;
        h.dut.m0_aw_size  = m0w.size;
        h.dut.m0_aw_burst = m0w.burst;
        h.dut.m0_w_valid  = (m0w.active && !m0w.w_done && m0w.w_delay == 0) ? 1 : 0;
        h.dut.m0_w_data   = m0w.active ? m0w.data[m0w.w_beat] : 0ULL;
        h.dut.m0_w_strb   = m0w.active ? m0w.strb[m0w.w_beat] : 0u;
        h.dut.m0_w_last   = (m0w.active && m0w.w_beat == m0w.len) ? 1 : 0;
        h.dut.m0_b_ready  = h.rng.chance(h.sp.m_bready_stall_pct) ? 0 : 1;

        h.dut.m0_ar_valid = (m0r.active && !m0r.ar_done) ? 1 : 0;
        h.dut.m0_ar_id    = m0r.id;
        h.dut.m0_ar_addr  = m0r.addr;
        h.dut.m0_ar_len   = m0r.len;
        h.dut.m0_ar_size  = m0r.size;
        h.dut.m0_ar_burst = m0r.burst;
        h.dut.m0_r_ready  = h.rng.chance(h.sp.m_rready_stall_pct) ? 0 : 1;

        h.dut.m1_aw_valid = (m1w.active && !m1w.aw_done && m1w.aw_delay == 0) ? 1 : 0;
        h.dut.m1_aw_addr  = m1w.addr;
        h.dut.m1_aw_prot  = 0;
        h.dut.m1_w_valid  = (m1w.active && !m1w.w_done && m1w.w_delay == 0) ? 1 : 0;
        h.dut.m1_w_data   = m1w.data;
        h.dut.m1_w_strb   = m1w.strb;
        h.dut.m1_b_ready  = h.rng.chance(h.sp.m_bready_stall_pct) ? 0 : 1;

        h.dut.m1_ar_valid = (m1r.active && !m1r.ar_done) ? 1 : 0;
        h.dut.m1_ar_addr  = m1r.addr;
        h.dut.m1_ar_prot  = 0;
        h.dut.m1_r_ready  = h.rng.chance(h.sp.m_rready_stall_pct) ? 0 : 1;

        // Evaluate combinational handshakes before rising edge
        h.drive_slaves();
        h.dut.clock = 0;
        h.dut.eval();

        bool m0_aw_f = h.dut.m0_aw_valid && h.dut.m0_aw_ready;
        bool m0_w_f  = h.dut.m0_w_valid  && h.dut.m0_w_ready;
        bool m0_b_f  = h.dut.m0_b_valid  && h.dut.m0_b_ready;
        uint8_t m0_bid = h.dut.m0_b_id, m0_bresp = h.dut.m0_b_resp;

        bool m0_ar_f = h.dut.m0_ar_valid && h.dut.m0_ar_ready;
        bool m0_r_f  = h.dut.m0_r_valid  && h.dut.m0_r_ready;
        uint8_t m0_rid = h.dut.m0_r_id, m0_rresp = h.dut.m0_r_resp, m0_rlast = h.dut.m0_r_last;
        uint64_t m0_rdata = h.dut.m0_r_data;

        bool m1_aw_f = h.dut.m1_aw_valid && h.dut.m1_aw_ready;
        bool m1_w_f  = h.dut.m1_w_valid  && h.dut.m1_w_ready;
        bool m1_b_f  = h.dut.m1_b_valid  && h.dut.m1_b_ready;
        uint8_t m1_bresp = h.dut.m1_b_resp;

        bool m1_ar_f = h.dut.m1_ar_valid && h.dut.m1_ar_ready;
        bool m1_r_f  = h.dut.m1_r_valid  && h.dut.m1_r_ready;
        uint8_t m1_rresp = h.dut.m1_r_resp;
        uint32_t m1_rdata = h.dut.m1_r_data;

        // Check for orphan responses before stepping
        if (m0_b_f && !m0w.active) { std::cerr << "FAIL: orphan M0 B response\n"; return false; }
        if (m0_r_f && !m0r.active) { std::cerr << "FAIL: orphan M0 R response\n"; return false; }
        if (m1_b_f && !m1w.active) { std::cerr << "FAIL: orphan M1 B response\n"; return false; }
        if (m1_r_f && !m1r.active) { std::cerr << "FAIL: orphan M1 R response\n"; return false; }

        if (!h.step_cycle_post_eval_zero(&obs)) return false;

        // Advance M0 write
        if (m0w.active) {
            if (m0w.aw_delay > 0) --m0w.aw_delay;
            if (m0w.w_delay > 0)  --m0w.w_delay;
            if (m0_aw_f) m0w.aw_done = true;
            if (m0_w_f) {
                if (m0w.w_beat == m0w.len) m0w.w_done = true;
                else ++m0w.w_beat;
            }
            if (m0_b_f) {
                uint8_t exp_resp = m0w.unmapped ? 3u : 0u;
                if (!m0w.aw_done || !m0w.w_done || m0_bid != m0w.id || m0_bresp != exp_resp) {
                    std::cerr << "FAIL: M0 WR check failed id=" << int(m0_bid) << "/" << int(m0w.id)
                              << " resp=" << int(m0_bresp) << "/" << int(exp_resp) << "\n";
                    return false;
                }
                if (m0w.len > 0) ++m0w.bursts;
                if (m0w.unmapped) ++m0w.decerrs;
                ++m0w.completed;
                m0w.active = false;
            } else if (++m0w.wait_cycles > 2000) {
                std::cerr << "FAIL: M0 WR deadlock timeout at cycle " << h.total_cycles << "\n";
                return false;
            }
        }

        // Advance M0 read
        if (m0r.active) {
            if (m0_ar_f) m0r.ar_done = true;
            if (m0_r_f) {
                uint8_t exp_resp = m0r.unmapped ? 3u : 0u;
                uint8_t exp_last = (m0r.r_beat == m0r.len) ? 1u : 0u;
                uint64_t exp_data = 0ULL;
                if (!m0r.unmapped) {
                    if (h.m0_exp_rbeats.empty()) {
                        std::cerr << "FAIL: M0 R beat arrived without slave sample\n";
                        return false;
                    }
                    exp_data = h.m0_exp_rbeats.front();
                    h.m0_exp_rbeats.erase(h.m0_exp_rbeats.begin());
                }
                if (!m0r.ar_done || m0_rid != m0r.id || m0_rresp != exp_resp ||
                    m0_rlast != exp_last || m0_rdata != exp_data) {
                    std::cerr << "FAIL: M0 RD beat mismatch addr=0x" << std::hex << m0r.addr
                              << " beat=" << std::dec << int(m0r.r_beat) << "/" << int(m0r.len)
                              << " got data=0x" << std::hex << m0_rdata << " exp=0x" << exp_data
                              << " resp=" << std::dec << int(m0_rresp) << "/" << int(exp_resp)
                              << " last=" << int(m0_rlast) << "/" << int(exp_last) << "\n";
                    return false;
                }
                if (m0_rlast) {
                    if (m0r.len > 0) ++m0r.bursts;
                    if (m0r.unmapped) ++m0r.decerrs;
                    ++m0r.completed;
                    m0r.active = false;
                } else {
                    ++m0r.r_beat;
                }
            } else if (++m0r.wait_cycles > 2000) {
                std::cerr << "FAIL: M0 RD deadlock timeout at cycle " << h.total_cycles << "\n";
                return false;
            }
        }

        // Advance M1 write
        if (m1w.active) {
            if (m1w.aw_delay > 0) --m1w.aw_delay;
            if (m1w.w_delay > 0)  --m1w.w_delay;
            if (m1_aw_f) m1w.aw_done = true;
            if (m1_w_f)  m1w.w_done = true;
            if (m1_b_f) {
                uint8_t exp_resp = m1w.unmapped ? 3u : 0u;
                if (!m1w.aw_done || !m1w.w_done || m1_bresp != exp_resp) {
                    std::cerr << "FAIL: M1 WR check failed addr=0x" << std::hex << m1w.addr
                              << " resp=" << std::dec << int(m1_bresp) << "/" << int(exp_resp) << "\n";
                    return false;
                }
                if (m1w.unmapped) ++m1w.decerrs;
                else if (m1w.addr >= 0x10000000u && m1w.addr < 0x10001000u) ++m1w.bridged;
                else ++m1w.local_cnt;
                ++m1w.completed;
                m1w.active = false;
            } else if (++m1w.wait_cycles > 2000) {
                std::cerr << "FAIL: M1 WR deadlock timeout at cycle " << h.total_cycles << "\n";
                return false;
            }
        }

        // Advance M1 read
        if (m1r.active) {
            if (m1_ar_f) m1r.ar_done = true;
            if (m1_r_f) {
                uint8_t exp_resp = m1r.unmapped ? 3u : 0u;
                uint32_t exp_data = 0u;
                if (!m1r.unmapped) {
                    if (h.m1_exp_rbeats.empty()) {
                        std::cerr << "FAIL: M1 R beat arrived without slave sample\n";
                        return false;
                    }
                    exp_data = h.m1_exp_rbeats.front();
                    h.m1_exp_rbeats.erase(h.m1_exp_rbeats.begin());
                }
                if (!m1r.ar_done || m1_rresp != exp_resp || m1_rdata != exp_data) {
                    std::cerr << "FAIL: M1 RD mismatch addr=0x" << std::hex << m1r.addr
                              << " got data=0x" << m1_rdata << " exp=0x" << exp_data
                              << " resp=" << std::dec << int(m1_rresp) << "/" << int(exp_resp) << "\n";
                    return false;
                }
                if (m1r.unmapped) ++m1r.decerrs;
                else if (m1r.addr >= 0x10000000u && m1r.addr < 0x10001000u) ++m1r.bridged;
                else ++m1r.local_cnt;
                ++m1r.completed;
                m1r.active = false;
            } else if (++m1r.wait_cycles > 2000) {
                std::cerr << "FAIL: M1 RD deadlock timeout at cycle " << h.total_cycles << "\n";
                return false;
            }
        }
    }

    if (!h.m0_exp_rbeats.empty() || !h.m1_exp_rbeats.empty()) {
        std::cerr << "FAIL: leftover unconsumed slave read samples m0=" << h.m0_exp_rbeats.size()
                  << " m1=" << h.m1_exp_rbeats.size() << "\n";
        return false;
    }

    // End-of-torture full byte-for-byte comparison of every slave against independent master-driven golden memory
    auto check_eq = [](const char* label, const std::vector<uint8_t>& got, const std::vector<uint8_t>& exp) -> bool {
        if (got != exp) {
            for (size_t i = 0; i < got.size(); ++i) {
                if (got[i] != exp[i]) {
                    std::cerr << "FAIL: golden memory mismatch in " << label << " at byte 0x" << std::hex << i
                              << " got=0x" << int(got[i]) << " exp=0x" << int(exp[i]) << std::dec << "\n";
                    return false;
                }
            }
        }
        return true;
    };
    if (!check_eq("xsram",   h.xsram.mem,   h.xsram.golden))   return false;
    if (!check_eq("xclint",  h.xclint.mem,  h.xclint.golden))  return false;
    if (!check_eq("smem0",   h.smem.mem0,   h.smem.golden0))   return false;
    if (!check_eq("smem1",   h.smem.mem1,   h.smem.golden1))   return false;
    if (!check_eq("suart",   h.suart.mem0,  h.suart.golden0))  return false;
    if (!check_eq("splic",   h.splic.mem0,  h.splic.golden0))  return false;
    if (!check_eq("sstress", h.sstress.mem0,h.sstress.golden0))return false;
    if (!check_eq("subridge",h.sub.mem0,    h.sub.golden0))    return false;

    uint64_t total_tx = m0w.completed + m0r.completed + m1w.completed + m1r.completed;
    std::cout << "[bus-stress] Torture completed: " << total_tx << " txns ("
              << "M0_WR=" << m0w.completed << ", M0_RD=" << m0r.completed
              << ", M1_WR=" << m1w.completed << ", M1_RD=" << m1r.completed << ")\n"
              << "[bus-stress]   M0 bursts=" << (m0w.bursts + m0r.bursts)
              << " W-before-AW=" << (m0w.w_before_aw_cnt + m1w.w_before_aw_cnt)
              << " M1_bridged=" << (m1w.bridged + m1r.bridged)
              << " M1_local=" << (m1w.local_cnt + m1r.local_cnt)
              << " DECERR=" << (m0w.decerrs + m0r.decerrs + m1w.decerrs + m1r.decerrs)
              << " cycles=" << h.total_cycles << "\n"
              << "[bus-stress]   Byte-for-byte golden memory match across all 7 slaves: PASS\n";
    return true;
}

} // namespace

int main(int argc, char** argv) {
    Verilated::commandArgs(argc, argv);
    std::string trace_file;
    uint64_t torture_txns = 60000;
    bool inject_corrupt = false;
    bool skip_directed = false;
    for (int i = 1; i < argc; ++i) {
        if (std::strcmp(argv[i], "--traces") == 0 && i + 1 < argc) {
            trace_file = argv[++i];
        } else if (std::strcmp(argv[i], "--txns") == 0 && i + 1 < argc) {
            torture_txns = std::strtoull(argv[++i], nullptr, 10);
        } else if (std::strcmp(argv[i], "--inject-corrupt-byte") == 0) {
            inject_corrupt = true;
            skip_directed = true;
        }
    }

    Harness h;
    if (!trace_file.empty()) {
        uint64_t n_traces = 0, n_events = 0;
        if (!run_tlc_replay(h, trace_file, n_traces, n_events)) return 1;
        std::cout << "[bus-stress] PASS TLC Trace Replay: " << n_traces << " traces, "
                  << n_events << " linearized events, 0 mismatches, 0 SVA failures\n";
    }
    if (!skip_directed) {
        if (!run_directed_lane_coherence(h)) return 2;
        std::cout << "[bus-stress] PASS Directed 32b<->64b Narrow/Wide Lane Coherence\n";
    }
    if (!run_multimaster_torture(h, torture_txns, inject_corrupt)) return 3;
    std::cout << "[bus-stress] PASS ALL DETACHED MULTI-MASTER BUS STRESS CHECKS (0 SVA failures)\n";
    return 0;
}
"""


def write_replay_stream(traces_json: Path, out_txt: Path) -> tuple[int, int]:
    data = json.loads(traces_json.read_text(encoding="utf-8"))
    lines: list[str] = []
    n_events = 0
    for tr in data["traces"]:
        lines.append(f"TRACE {tr['name']}")
        for ev in tr["events"]:
            master = ev["master"]
            op = ev["op"]
            addr = ev["addr"]
            tid = ev.get("id", 0)
            v0 = ev.get("wLo", ev.get("wData", 0))
            v1 = ev.get("wHi", 0)
            wba = 1 if ev.get("wBeforeAw", False) else 0
            resp = ev["expResp"]
            e0 = ev.get("expLo", ev.get("expData", 0))
            e1 = ev.get("expHi", 0)
            lines.append(f"EV {master} {op} {addr} {tid} {v0} {v1} {wba} {resp} {e0} {e1}")
            n_events += 1
        fm = tr["finalMem"]
        lines.append(f"FINAL {fm['sharedLo']} {fm['sharedHi']} {fm['distLo']} {fm['distHi']} {fm['local']}")
    out_txt.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return len(data["traces"]), n_events


def count_sva_asserts(sv_files: list[Path]) -> int:
    pat = re.compile(r"\bassert\s+property\b")
    return sum(len(pat.findall(p.read_text(encoding="utf-8"))) for p in sv_files if p.is_file())


class TestDetachedBusStress(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.verilator = shutil.which("verilator")
        if cls.verilator is None:
            raise unittest.SkipTest("verilator not found in PATH")
        for fname in (
            "DitDahAxiLiteXbar32.sv",
            "DitDahAxiLiteToAxi4Bridge.sv",
            "DitDahA1SocAxiRouter.sv",
        ):
            p = FORMAL_RTL_DIR / fname
            if not p.is_file():
                raise FileNotFoundError(
                    f"Missing {p}; run 'make formal' or 'ditdah-soc-elaborate --design formal_ips --output build/formal_ips --formal-layers' first."
                )

    def test_detached_cascaded_tlc_replay_and_multimaster_torture(self) -> None:
        formal_dir = FORMAL_RTL_DIR / "formal"
        rtl_sources = [
            FORMAL_RTL_DIR / "DitDahAxiLiteXbar32.sv",
            FORMAL_RTL_DIR / "DitDahAxiLiteToAxi4Bridge.sv",
            FORMAL_RTL_DIR / "DitDahA1SocAxiRouter.sv",
        ]
        safety_sources = [
            formal_dir / "DitDahAxiLiteXbar32_Formal_Safety.sv",
            formal_dir / "layers-DitDahAxiLiteXbar32-Formal-Safety.sv",
            formal_dir / "DitDahAxiLiteToAxi4Bridge_Formal_Safety.sv",
            formal_dir / "layers-DitDahAxiLiteToAxi4Bridge-Formal-Safety.sv",
            formal_dir / "DitDahA1SocAxiRouter_Formal_Safety.sv",
            formal_dir / "layers-DitDahA1SocAxiRouter-Formal-Safety.sv",
        ]
        for p in [*rtl_sources, *safety_sources]:
            self.assertTrue(p.is_file(), f"Missing formal RTL/layer file: {p}")

        out_dir = REPO_ROOT / "build/sim_verilator/bus_stress"
        out_dir.mkdir(parents=True, exist_ok=True)
        top_sv = out_dir / "DitDahSocBusStressTop.sv"
        tb_cpp = out_dir / "tb_bus_stress.cpp"
        top_sv.write_text(BUS_STRESS_TOP_SV, encoding="utf-8")
        tb_cpp.write_text(BUS_STRESS_TB_CPP, encoding="utf-8")

        active_sva = count_sva_asserts([*safety_sources, top_sv])
        self.assertGreaterEqual(active_sva, 128, f"Expected >= 128 active SVA assertions, got {active_sva}")

        # Ensure TLC replay traces exist (generate via run_tla.py --traces-only if TLC_JAR is available)
        traces_json = TLA_TRACES_JSON
        if not traces_json.is_file() and (os.environ.get("TLC_JAR") or os.environ.get("TLA2TOOLS_JAR")):
            subprocess.run([sys.executable, str(RUN_TLA_PY), "--traces-only"], check=True)
        self.assertTrue(
            traces_json.is_file(),
            f"Missing TLC replay traces at {traces_json}; run 'make verify-bus-tla' or set TLC_JAR.",
        )
        replay_txt = out_dir / "tlc_replay.txt"
        n_traces, n_events = write_replay_stream(traces_json, replay_txt)
        self.assertGreaterEqual(n_traces, 8)
        self.assertGreaterEqual(n_events, 100)

        build_cmd = [
            self.verilator,
            "--cc",
            "--exe",
            "--build",
            "--assert",
            "-j",
            "4",
            "-O2",
            "-Wno-fatal",
            "-Wno-DECLFILENAME",
            "-Wno-WIDTHEXPAND",
            "-Wno-WIDTHTRUNC",
            "-Wno-UNUSEDSIGNAL",
            "-Wno-UNUSEDPARAM",
            "-Wno-PINCONNECTEMPTY",
            "-Wno-CASEINCOMPLETE",
            f"-I{formal_dir}",
            "--top-module",
            "DitDahSocBusStressTop",
            "--Mdir",
            str(out_dir),
            "-CFLAGS",
            "-O2",
            *[str(p) for p in rtl_sources],
            *[str(p) for p in safety_sources],
            str(top_sv),
            str(tb_cpp),
        ]
        subprocess.run(build_cmd, check=True)

        root_cpps = sorted(out_dir.glob("VDitDahSocBusStressTop___024root*.cpp"))
        self.assertTrue(root_cpps, f"No Verilated root C++ files found in {out_dir}")
        compiled_sva = sum(p.read_text(encoding="utf-8").count("Assertion failed") for p in root_cpps)
        self.assertGreaterEqual(
            compiled_sva,
            125,
            f"Expected >= 125 compiled runtime SVA assertions across {len(root_cpps)} root files, got {compiled_sva}",
        )

        exe = out_dir / "VDitDahSocBusStressTop"
        txns = int(os.environ.get("BUS_STRESS_TXNS", "60000"))
        res = subprocess.run(
            [str(exe), "--traces", str(replay_txt), "--txns", str(txns)],
            check=True,
            capture_output=True,
            text=True,
        )
        print(f"[bus-stress] Declared SVA: {active_sva} | Compiled Verilator --assert runtime SVA: {compiled_sva}")
        print(res.stdout, end="")
        self.assertIn("PASS TLC Trace Replay", res.stdout)
        self.assertIn("PASS Directed 32b<->64b Narrow/Wide Lane Coherence", res.stdout)
        self.assertIn("Byte-for-byte golden memory match across all 7 slaves: PASS", res.stdout)
        self.assertIn("PASS ALL DETACHED MULTI-MASTER BUS STRESS CHECKS", res.stdout)
        self.assertNotIn("Assertion failed", res.stderr)

        # Negative self-control: 1-byte write corruption must be caught by independent golden memory
        neg = subprocess.run(
            [str(exe), "--txns", "2000", "--inject-corrupt-byte"],
            capture_output=True,
            text=True,
        )
        self.assertNotEqual(neg.returncode, 0, "Golden scoreboard failed to catch injected 1-byte corruption")
        self.assertIn("mismatch", neg.stderr)
        print(f"[bus-stress] CAUGHT scoreboard negative control (1-byte corruption): {neg.stderr.strip().splitlines()[0]}")


if __name__ == "__main__":
    unittest.main()
