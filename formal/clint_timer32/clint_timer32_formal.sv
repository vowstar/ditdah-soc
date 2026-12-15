// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Formal proof harness binding Zaozi Formal/{Assume,Safety} layers onto
// Syntheke-generated DitDahClintTimer32 with synchronous initial reset.

module clint_timer32_formal (
    input logic        clock_clock,
    input logic        reset_reset,
    input logic        timeTick_tick,
    input logic        axi_aw_valid,
    input logic [31:0] axi_aw_bits_addr,
    input logic [2:0]  axi_aw_bits_prot,
    input logic        axi_w_valid,
    input logic [31:0] axi_w_bits_data,
    input logic [3:0]  axi_w_bits_strb,
    input logic        axi_b_ready,
    input logic        axi_ar_valid,
    input logic [31:0] axi_ar_bits_addr,
    input logic [2:0]  axi_ar_bits_prot,
    input logic        axi_r_ready
);
    logic        axi_aw_ready, axi_w_ready, axi_b_valid;
    logic [1:0]  axi_b_bits_resp, axi_r_bits_resp;
    logic        axi_ar_ready, axi_r_valid;
    logic [31:0] axi_r_bits_data;
    logic        msip_lines, mtip_lines;
    logic [63:0] timeValue_value;

    DitDahClintTimer32 dut (
        .clock_clock     (clock_clock),
        .reset_reset     (reset_reset),
        .timeTick_tick   (timeTick_tick),
        .axi_aw_ready    (axi_aw_ready),
        .axi_aw_valid    (axi_aw_valid),
        .axi_aw_bits_addr(axi_aw_bits_addr),
        .axi_aw_bits_prot(axi_aw_bits_prot),
        .axi_w_ready     (axi_w_ready),
        .axi_w_valid     (axi_w_valid),
        .axi_w_bits_data (axi_w_bits_data),
        .axi_w_bits_strb (axi_w_bits_strb),
        .axi_b_ready     (axi_b_ready),
        .axi_b_valid     (axi_b_valid),
        .axi_b_bits_resp (axi_b_bits_resp),
        .axi_ar_ready    (axi_ar_ready),
        .axi_ar_valid    (axi_ar_valid),
        .axi_ar_bits_addr(axi_ar_bits_addr),
        .axi_ar_bits_prot(axi_ar_bits_prot),
        .axi_r_ready     (axi_r_ready),
        .axi_r_valid     (axi_r_valid),
        .axi_r_bits_data (axi_r_bits_data),
        .axi_r_bits_resp (axi_r_bits_resp),
        .msip_lines      (msip_lines),
        .mtip_lines      (mtip_lines),
        .timeValue_value (timeValue_value)
    );

    logic past_valid;
    initial past_valid = 1'b0;
    always_ff @(posedge clock_clock) past_valid <= 1'b1;

    always_comb begin
        if (!past_valid) assume (reset_reset);
    end
endmodule
