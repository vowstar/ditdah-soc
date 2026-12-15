// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Formal proof harness over Syntheke-generated DitDahAxiLiteXbar32 (E1/E2) and
// DitDahA1SocAxiRouter (A1) with Zaozi Formal/{Assume,Safety} layers bound in.

module hetero_isolation_formal (
    input logic        clock_clock,
    input logic        reset_reset,

    // MCU AXI4-Lite master inputs
    input logic        mcu_aw_valid,
    input logic [31:0] mcu_aw_addr,
    input logic [2:0]  mcu_aw_prot,
    input logic        mcu_w_valid,
    input logic [31:0] mcu_w_data,
    input logic [3:0]  mcu_w_strb,
    input logic        mcu_b_ready,
    input logic        mcu_ar_valid,
    input logic [31:0] mcu_ar_addr,
    input logic [2:0]  mcu_ar_prot,
    input logic        mcu_r_ready,
    input logic [2:0]  m_aw_ready, m_w_ready, m_b_valid, m_ar_ready, m_r_valid,
    input logic [1:0]  m0_b_resp, m1_b_resp, m2_b_resp,
    input logic [1:0]  m0_r_resp, m1_r_resp, m2_r_resp,
    input logic [31:0] m0_r_data, m1_r_data, m2_r_data,

    // A1 AXI4 master inputs
    input logic        a1_aw_valid,
    input logic [1:0]  a1_aw_id,
    input logic [33:0] a1_aw_addr,
    input logic [7:0]  a1_aw_len,
    input logic [2:0]  a1_aw_size,
    input logic [1:0]  a1_aw_burst,
    input logic        a1_aw_lock,
    input logic [3:0]  a1_aw_cache,
    input logic [2:0]  a1_aw_prot,
    input logic [3:0]  a1_aw_qos,
    input logic [3:0]  a1_aw_region,
    input logic        a1_w_valid,
    input logic [63:0] a1_w_data,
    input logic [7:0]  a1_w_strb,
    input logic        a1_w_last,
    input logic        a1_b_ready,
    input logic        a1_ar_valid,
    input logic [1:0]  a1_ar_id,
    input logic [33:0] a1_ar_addr,
    input logic [7:0]  a1_ar_len,
    input logic [2:0]  a1_ar_size,
    input logic [1:0]  a1_ar_burst,
    input logic        a1_ar_lock,
    input logic [3:0]  a1_ar_cache,
    input logic [2:0]  a1_ar_prot,
    input logic [3:0]  a1_ar_qos,
    input logic [3:0]  a1_ar_region,
    input logic        a1_r_ready,
    input logic [4:0]  a1m_aw_ready, a1m_w_ready, a1m_b_valid, a1m_ar_ready, a1m_r_valid, a1m_r_last
);
    logic mcu_aw_ready, mcu_w_ready, mcu_b_valid, mcu_ar_ready, mcu_r_valid;
    logic [1:0]  mcu_b_resp, mcu_r_resp;
    logic [31:0] mcu_r_data;
    logic [2:0]  m_aw_valid, m_w_valid, m_b_ready, m_ar_valid, m_r_ready;

    DitDahAxiLiteXbar32 u_mcu_xbar (
        .clock_clock(clock_clock), .reset_reset(reset_reset),
        .cpu_aw_ready(mcu_aw_ready), .cpu_aw_valid(mcu_aw_valid), .cpu_aw_bits_addr(mcu_aw_addr), .cpu_aw_bits_prot(mcu_aw_prot),
        .cpu_w_ready(mcu_w_ready),   .cpu_w_valid(mcu_w_valid),   .cpu_w_bits_data(mcu_w_data),   .cpu_w_bits_strb(mcu_w_strb),
        .cpu_b_ready(mcu_b_ready),   .cpu_b_valid(mcu_b_valid),   .cpu_b_bits_resp(mcu_b_resp),
        .cpu_ar_ready(mcu_ar_ready), .cpu_ar_valid(mcu_ar_valid), .cpu_ar_bits_addr(mcu_ar_addr), .cpu_ar_bits_prot(mcu_ar_prot),
        .cpu_r_ready(mcu_r_ready),   .cpu_r_valid(mcu_r_valid),   .cpu_r_bits_data(mcu_r_data),   .cpu_r_bits_resp(mcu_r_resp),

        .sram_aw_ready(m_aw_ready[0]), .sram_aw_valid(m_aw_valid[0]), .sram_aw_bits_addr(), .sram_aw_bits_prot(),
        .sram_w_ready(m_w_ready[0]),   .sram_w_valid(m_w_valid[0]),   .sram_w_bits_data(),  .sram_w_bits_strb(),
        .sram_b_ready(m_b_ready[0]),   .sram_b_valid(m_b_valid[0]),   .sram_b_bits_resp(m0_b_resp),
        .sram_ar_ready(m_ar_ready[0]), .sram_ar_valid(m_ar_valid[0]), .sram_ar_bits_addr(), .sram_ar_bits_prot(),
        .sram_r_ready(m_r_ready[0]),   .sram_r_valid(m_r_valid[0]),   .sram_r_bits_data(m0_r_data), .sram_r_bits_resp(m0_r_resp),

        .clint_aw_ready(m_aw_ready[1]), .clint_aw_valid(m_aw_valid[1]), .clint_aw_bits_addr(), .clint_aw_bits_prot(),
        .clint_w_ready(m_w_ready[1]),   .clint_w_valid(m_w_valid[1]),   .clint_w_bits_data(),  .clint_w_bits_strb(),
        .clint_b_ready(m_b_ready[1]),   .clint_b_valid(m_b_valid[1]),   .clint_b_bits_resp(m1_b_resp),
        .clint_ar_ready(m_ar_ready[1]), .clint_ar_valid(m_ar_valid[1]), .clint_ar_bits_addr(), .clint_ar_bits_prot(),
        .clint_r_ready(m_r_ready[1]),   .clint_r_valid(m_r_valid[1]),   .clint_r_bits_data(m1_r_data), .clint_r_bits_resp(m1_r_resp),

        .uart_aw_ready(m_aw_ready[2]), .uart_aw_valid(m_aw_valid[2]), .uart_aw_bits_addr(), .uart_aw_bits_prot(),
        .uart_w_ready(m_w_ready[2]),   .uart_w_valid(m_w_valid[2]),   .uart_w_bits_data(),  .uart_w_bits_strb(),
        .uart_b_ready(m_b_ready[2]),   .uart_b_valid(m_b_valid[2]),   .uart_b_bits_resp(m2_b_resp),
        .uart_ar_ready(m_ar_ready[2]), .uart_ar_valid(m_ar_valid[2]), .uart_ar_bits_addr(), .uart_ar_bits_prot(),
        .uart_r_ready(m_r_ready[2]),   .uart_r_valid(m_r_valid[2]),   .uart_r_bits_data(m2_r_data), .uart_r_bits_resp(m2_r_resp)
    );

    logic a1_aw_ready, a1_w_ready, a1_b_valid, a1_ar_ready, a1_r_valid, a1_r_last;
    logic [1:0]  a1_b_id, a1_b_resp, a1_r_id, a1_r_resp;
    logic [63:0] a1_r_data;
    logic [4:0]  a1m_aw_valid, a1m_w_valid, a1m_b_ready, a1m_ar_valid, a1m_r_ready;

    DitDahA1SocAxiRouter u_a1_router (
        .clock_clock(clock_clock), .reset_reset(reset_reset),
        .cpu_aw_ready(a1_aw_ready), .cpu_aw_valid(a1_aw_valid), .cpu_aw_bits_id(a1_aw_id), .cpu_aw_bits_addr(a1_aw_addr),
        .cpu_aw_bits_len(a1_aw_len), .cpu_aw_bits_size(a1_aw_size), .cpu_aw_bits_burst(a1_aw_burst), .cpu_aw_bits_lock(a1_aw_lock),
        .cpu_aw_bits_cache(a1_aw_cache), .cpu_aw_bits_prot(a1_aw_prot), .cpu_aw_bits_qos(a1_aw_qos), .cpu_aw_bits_region(a1_aw_region),
        .cpu_w_ready(a1_w_ready), .cpu_w_valid(a1_w_valid), .cpu_w_bits_data(a1_w_data), .cpu_w_bits_strb(a1_w_strb), .cpu_w_bits_last(a1_w_last),
        .cpu_b_ready(a1_b_ready), .cpu_b_valid(a1_b_valid), .cpu_b_bits_id(a1_b_id), .cpu_b_bits_resp(a1_b_resp),
        .cpu_ar_ready(a1_ar_ready), .cpu_ar_valid(a1_ar_valid), .cpu_ar_bits_id(a1_ar_id), .cpu_ar_bits_addr(a1_ar_addr),
        .cpu_ar_bits_len(a1_ar_len), .cpu_ar_bits_size(a1_ar_size), .cpu_ar_bits_burst(a1_ar_burst), .cpu_ar_bits_lock(a1_ar_lock),
        .cpu_ar_bits_cache(a1_ar_cache), .cpu_ar_bits_prot(a1_ar_prot), .cpu_ar_bits_qos(a1_ar_qos), .cpu_ar_bits_region(a1_ar_region),
        .cpu_r_ready(a1_r_ready), .cpu_r_valid(a1_r_valid), .cpu_r_bits_id(a1_r_id), .cpu_r_bits_data(a1_r_data), .cpu_r_bits_resp(a1_r_resp), .cpu_r_bits_last(a1_r_last),

        .mem_aw_ready(a1m_aw_ready[0]), .mem_aw_valid(a1m_aw_valid[0]), .mem_aw_bits_id(), .mem_aw_bits_addr(), .mem_aw_bits_len(), .mem_aw_bits_size(), .mem_aw_bits_burst(), .mem_aw_bits_lock(), .mem_aw_bits_cache(), .mem_aw_bits_prot(), .mem_aw_bits_qos(), .mem_aw_bits_region(),
        .mem_w_ready(a1m_w_ready[0]), .mem_w_valid(a1m_w_valid[0]), .mem_w_bits_data(), .mem_w_bits_strb(), .mem_w_bits_last(),
        .mem_b_ready(a1m_b_ready[0]), .mem_b_valid(a1m_b_valid[0]), .mem_b_bits_id(2'd0), .mem_b_bits_resp(2'd0),
        .mem_ar_ready(a1m_ar_ready[0]), .mem_ar_valid(a1m_ar_valid[0]), .mem_ar_bits_id(), .mem_ar_bits_addr(), .mem_ar_bits_len(), .mem_ar_bits_size(), .mem_ar_bits_burst(), .mem_ar_bits_lock(), .mem_ar_bits_cache(), .mem_ar_bits_prot(), .mem_ar_bits_qos(), .mem_ar_bits_region(),
        .mem_r_ready(a1m_r_ready[0]), .mem_r_valid(a1m_r_valid[0]), .mem_r_bits_id(2'd0), .mem_r_bits_data(64'd0), .mem_r_bits_resp(2'd0), .mem_r_bits_last(a1m_r_last[0]),

        .uart_aw_ready(a1m_aw_ready[1]), .uart_aw_valid(a1m_aw_valid[1]), .uart_aw_bits_id(), .uart_aw_bits_addr(), .uart_aw_bits_len(), .uart_aw_bits_size(), .uart_aw_bits_burst(), .uart_aw_bits_lock(), .uart_aw_bits_cache(), .uart_aw_bits_prot(), .uart_aw_bits_qos(), .uart_aw_bits_region(),
        .uart_w_ready(a1m_w_ready[1]), .uart_w_valid(a1m_w_valid[1]), .uart_w_bits_data(), .uart_w_bits_strb(), .uart_w_bits_last(),
        .uart_b_ready(a1m_b_ready[1]), .uart_b_valid(a1m_b_valid[1]), .uart_b_bits_id(2'd0), .uart_b_bits_resp(2'd0),
        .uart_ar_ready(a1m_ar_ready[1]), .uart_ar_valid(a1m_ar_valid[1]), .uart_ar_bits_id(), .uart_ar_bits_addr(), .uart_ar_bits_len(), .uart_ar_bits_size(), .uart_ar_bits_burst(), .uart_ar_bits_lock(), .uart_ar_bits_cache(), .uart_ar_bits_prot(), .uart_ar_bits_qos(), .uart_ar_bits_region(),
        .uart_r_ready(a1m_r_ready[1]), .uart_r_valid(a1m_r_valid[1]), .uart_r_bits_id(2'd0), .uart_r_bits_data(64'd0), .uart_r_bits_resp(2'd0), .uart_r_bits_last(a1m_r_last[1]),

        .plic_aw_ready(a1m_aw_ready[2]), .plic_aw_valid(a1m_aw_valid[2]), .plic_aw_bits_id(), .plic_aw_bits_addr(), .plic_aw_bits_len(), .plic_aw_bits_size(), .plic_aw_bits_burst(), .plic_aw_bits_lock(), .plic_aw_bits_cache(), .plic_aw_bits_prot(), .plic_aw_bits_qos(), .plic_aw_bits_region(),
        .plic_w_ready(a1m_w_ready[2]), .plic_w_valid(a1m_w_valid[2]), .plic_w_bits_data(), .plic_w_bits_strb(), .plic_w_bits_last(),
        .plic_b_ready(a1m_b_ready[2]), .plic_b_valid(a1m_b_valid[2]), .plic_b_bits_id(2'd0), .plic_b_bits_resp(2'd0),
        .plic_ar_ready(a1m_ar_ready[2]), .plic_ar_valid(a1m_ar_valid[2]), .plic_ar_bits_id(), .plic_ar_bits_addr(), .plic_ar_bits_len(), .plic_ar_bits_size(), .plic_ar_bits_burst(), .plic_ar_bits_lock(), .plic_ar_bits_cache(), .plic_ar_bits_prot(), .plic_ar_bits_qos(), .plic_ar_bits_region(),
        .plic_r_ready(a1m_r_ready[2]), .plic_r_valid(a1m_r_valid[2]), .plic_r_bits_id(2'd0), .plic_r_bits_data(64'd0), .plic_r_bits_resp(2'd0), .plic_r_bits_last(a1m_r_last[2]),

        .stress_aw_ready(a1m_aw_ready[3]), .stress_aw_valid(a1m_aw_valid[3]), .stress_aw_bits_id(), .stress_aw_bits_addr(), .stress_aw_bits_len(), .stress_aw_bits_size(), .stress_aw_bits_burst(), .stress_aw_bits_lock(), .stress_aw_bits_cache(), .stress_aw_bits_prot(), .stress_aw_bits_qos(), .stress_aw_bits_region(),
        .stress_w_ready(a1m_w_ready[3]), .stress_w_valid(a1m_w_valid[3]), .stress_w_bits_data(), .stress_w_bits_strb(), .stress_w_bits_last(),
        .stress_b_ready(a1m_b_ready[3]), .stress_b_valid(a1m_b_valid[3]), .stress_b_bits_id(2'd0), .stress_b_bits_resp(2'd0),
        .stress_ar_ready(a1m_ar_ready[3]), .stress_ar_valid(a1m_ar_valid[3]), .stress_ar_bits_id(), .stress_ar_bits_addr(), .stress_ar_bits_len(), .stress_ar_bits_size(), .stress_ar_bits_burst(), .stress_ar_bits_lock(), .stress_ar_bits_cache(), .stress_ar_bits_prot(), .stress_ar_bits_qos(), .stress_ar_bits_region(),
        .stress_r_ready(a1m_r_ready[3]), .stress_r_valid(a1m_r_valid[3]), .stress_r_bits_id(2'd0), .stress_r_bits_data(64'd0), .stress_r_bits_resp(2'd0), .stress_r_bits_last(a1m_r_last[3]),

        .ubridge_aw_ready(a1m_aw_ready[4]), .ubridge_aw_valid(a1m_aw_valid[4]), .ubridge_aw_bits_id(), .ubridge_aw_bits_addr(), .ubridge_aw_bits_len(), .ubridge_aw_bits_size(), .ubridge_aw_bits_burst(), .ubridge_aw_bits_lock(), .ubridge_aw_bits_cache(), .ubridge_aw_bits_prot(), .ubridge_aw_bits_qos(), .ubridge_aw_bits_region(),
        .ubridge_w_ready(a1m_w_ready[4]), .ubridge_w_valid(a1m_w_valid[4]), .ubridge_w_bits_data(), .ubridge_w_bits_strb(), .ubridge_w_bits_last(),
        .ubridge_b_ready(a1m_b_ready[4]), .ubridge_b_valid(a1m_b_valid[4]), .ubridge_b_bits_id(2'd0), .ubridge_b_bits_resp(2'd0),
        .ubridge_ar_ready(a1m_ar_ready[4]), .ubridge_ar_valid(a1m_ar_valid[4]), .ubridge_ar_bits_id(), .ubridge_ar_bits_addr(), .ubridge_ar_bits_len(), .ubridge_ar_bits_size(), .ubridge_ar_bits_burst(), .ubridge_ar_bits_lock(), .ubridge_ar_bits_cache(), .ubridge_ar_bits_prot(), .ubridge_ar_bits_qos(), .ubridge_ar_bits_region(),
        .ubridge_r_ready(a1m_r_ready[4]), .ubridge_r_valid(a1m_r_valid[4]), .ubridge_r_bits_id(2'd0), .ubridge_r_bits_data(64'd0), .ubridge_r_bits_resp(2'd0), .ubridge_r_bits_last(a1m_r_last[4])
    );

    logic past_valid;
    initial past_valid = 1'b0;
    always_ff @(posedge clock_clock) past_valid <= 1'b1;

    always_comb begin
        if (!past_valid) assume (reset_reset);
    end

    always_ff @(posedge clock_clock) begin
        if (past_valid) begin
            // A1-only addresses read by E1/E2 strictly return DECERR (2'b11) without hitting any MCU slave
            if (!$past(reset_reset) && $past(mcu_ar_valid && mcu_ar_ready)) begin
                if ($past(mcu_ar_addr) >= 32'h8000_0000 ||
                    $past(mcu_ar_addr[31:12]) == 20'h10010 ||
                    $past(mcu_ar_addr[31:12]) == 20'h10020 ||
                    ($past(mcu_ar_addr) >= 32'h0c00_0000 && $past(mcu_ar_addr) < 32'h1000_0000)) begin
                    assert (mcu_r_valid && mcu_r_resp == 2'b11 && m_ar_valid == 3'b000);
                    cover (mcu_r_valid && mcu_r_resp == 2'b11 && m_ar_valid == 3'b000);
                end
            end
            // E1/E2 low SRAM addresses read by A1 strictly return DECERR (2'b11) without hitting any A1 slave
            if (!$past(reset_reset) && $past(a1_ar_valid && a1_ar_ready)) begin
                if ($past(a1_ar_addr) < 34'h0001_0000) begin
                    assert (a1_r_valid && a1_r_resp == 2'b11 && a1m_ar_valid == 5'b00000);
                    cover (a1_r_valid && a1_r_resp == 2'b11 && a1m_ar_valid == 5'b00000);
                end
            end
        end
    end
endmodule
