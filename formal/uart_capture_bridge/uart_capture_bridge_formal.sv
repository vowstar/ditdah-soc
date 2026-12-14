// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Formal proof harness binding Zaozi Formal/{Assume,Safety} layers onto
// Syntheke-generated DitDahUartBridge with synchronous initial reset.

module uart_capture_bridge_formal (
    input logic        clock_clock,
    input logic        reset_reset,
    input logic        axi_aw_valid,
    input logic [1:0]  axi_aw_bits_id,
    input logic [33:0] axi_aw_bits_addr,
    input logic [7:0]  axi_aw_bits_len,
    input logic [2:0]  axi_aw_bits_size,
    input logic [1:0]  axi_aw_bits_burst,
    input logic        axi_aw_bits_lock,
    input logic [3:0]  axi_aw_bits_cache,
    input logic [2:0]  axi_aw_bits_prot,
    input logic [3:0]  axi_aw_bits_qos,
    input logic [3:0]  axi_aw_bits_region,
    input logic        axi_w_valid,
    input logic [63:0] axi_w_bits_data,
    input logic [7:0]  axi_w_bits_strb,
    input logic        axi_w_bits_last,
    input logic        axi_b_ready,
    input logic        axi_ar_valid,
    input logic [1:0]  axi_ar_bits_id,
    input logic [33:0] axi_ar_bits_addr,
    input logic [7:0]  axi_ar_bits_len,
    input logic [2:0]  axi_ar_bits_size,
    input logic [1:0]  axi_ar_bits_burst,
    input logic        axi_ar_bits_lock,
    input logic [3:0]  axi_ar_bits_cache,
    input logic [2:0]  axi_ar_bits_prot,
    input logic [3:0]  axi_ar_bits_qos,
    input logic [3:0]  axi_ar_bits_region,
    input logic        axi_r_ready,
    input logic        ch0_valid,
    input logic [7:0]  ch0_data,
    input logic        ch1_valid,
    input logic [7:0]  ch1_data
);
    logic        axi_aw_ready, axi_w_ready, axi_b_valid;
    logic [1:0]  axi_b_bits_id, axi_b_bits_resp;
    logic        axi_ar_ready, axi_r_valid, axi_r_bits_last;
    logic [1:0]  axi_r_bits_id, axi_r_bits_resp;
    logic [63:0] axi_r_bits_data;

    DitDahUartBridge dut (
        .clock_clock       (clock_clock),
        .reset_reset       (reset_reset),
        .axi_aw_ready      (axi_aw_ready),
        .axi_aw_valid      (axi_aw_valid),
        .axi_aw_bits_id    (axi_aw_bits_id),
        .axi_aw_bits_addr  (axi_aw_bits_addr),
        .axi_aw_bits_len   (axi_aw_bits_len),
        .axi_aw_bits_size  (axi_aw_bits_size),
        .axi_aw_bits_burst (axi_aw_bits_burst),
        .axi_aw_bits_lock  (axi_aw_bits_lock),
        .axi_aw_bits_cache (axi_aw_bits_cache),
        .axi_aw_bits_prot  (axi_aw_bits_prot),
        .axi_aw_bits_qos   (axi_aw_bits_qos),
        .axi_aw_bits_region(axi_aw_bits_region),
        .axi_w_ready       (axi_w_ready),
        .axi_w_valid       (axi_w_valid),
        .axi_w_bits_data   (axi_w_bits_data),
        .axi_w_bits_strb   (axi_w_bits_strb),
        .axi_w_bits_last   (axi_w_bits_last),
        .axi_b_ready       (axi_b_ready),
        .axi_b_valid       (axi_b_valid),
        .axi_b_bits_id     (axi_b_bits_id),
        .axi_b_bits_resp   (axi_b_bits_resp),
        .axi_ar_ready      (axi_ar_ready),
        .axi_ar_valid      (axi_ar_valid),
        .axi_ar_bits_id    (axi_ar_bits_id),
        .axi_ar_bits_addr  (axi_ar_bits_addr),
        .axi_ar_bits_len   (axi_ar_bits_len),
        .axi_ar_bits_size  (axi_ar_bits_size),
        .axi_ar_bits_burst (axi_ar_bits_burst),
        .axi_ar_bits_lock  (axi_ar_bits_lock),
        .axi_ar_bits_cache (axi_ar_bits_cache),
        .axi_ar_bits_prot  (axi_ar_bits_prot),
        .axi_ar_bits_qos   (axi_ar_bits_qos),
        .axi_ar_bits_region(axi_ar_bits_region),
        .axi_r_ready       (axi_r_ready),
        .axi_r_valid       (axi_r_valid),
        .axi_r_bits_id     (axi_r_bits_id),
        .axi_r_bits_data   (axi_r_bits_data),
        .axi_r_bits_resp   (axi_r_bits_resp),
        .axi_r_bits_last   (axi_r_bits_last),
        .ch0_valid         (ch0_valid),
        .ch0_data          (ch0_data),
        .ch1_valid         (ch1_valid),
        .ch1_data          (ch1_data)
    );

    logic past_valid;
    initial past_valid = 1'b0;
    always_ff @(posedge clock_clock) past_valid <= 1'b1;

    always_comb begin
        if (!past_valid) assume (reset_reset);
    end
endmodule
