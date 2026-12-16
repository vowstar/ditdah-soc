// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Technology-independent ASIC clock-gating, clock-mux, reset-sync, and CDC primitives.
// Replace behavioral bodies with target-technology standard cells during physical implementation.

module DitDahAsicIcg (
    input  logic clk_i,
    input  logic en_i,
    input  logic test_en_i,
    output logic gclk_o
);
    logic en_latch_q;
    always_latch begin
        if (!clk_i) en_latch_q = en_i || test_en_i;
    end
    assign gclk_o = clk_i && en_latch_q;
endmodule

// Offline static DFT test-clock mux (test_mode_i is static during scan/ATPG).
// Preserve with dont_touch and substitute a target-technology clock-mux cell in synthesis.
module DitDahAsicClockMux (
    input  logic func_clk_i,
    input  logic scan_clk_i,
    input  logic test_mode_i,
    output logic clk_o
);
    assign clk_o = test_mode_i ? scan_clk_i : func_clk_i;
endmodule

module DitDahAsicResetSync (
    input  logic clk_i,
    input  logic rst_n_i,
    input  logic test_mode_i,
    output logic rst_n_o
);
    logic [1:0] sync_q;
    always_ff @(posedge clk_i or negedge rst_n_i) begin
        if (!rst_n_i) sync_q <= 2'b00;
        else          sync_q <= {sync_q[0], 1'b1};
    end
    assign rst_n_o = test_mode_i ? rst_n_i : sync_q[1];
endmodule

module DitDahAsicCdcSync2 #(
    parameter int WIDTH = 1
) (
    input  logic             clk_i,
    input  logic             rst_n,
    input  logic [WIDTH-1:0] d_i,
    output logic [WIDTH-1:0] q_o
);
    logic [WIDTH-1:0] s1_q, s2_q;
    always_ff @(posedge clk_i) begin
        if (!rst_n) begin
            s1_q <= '0;
            s2_q <= '0;
        end else begin
            s1_q <= d_i;
            s2_q <= s1_q;
        end
    end
    assign q_o = s2_q;
endmodule

module DitDahAsicRtcTickSync (
    input  logic sys_clk_i,
    input  logic sys_rst_n_i,
    input  logic rtc_clk_i,
    input  logic rtc_rst_n_i,
    input  logic test_mode_i,
    output logic tick_o
);
    logic       rtc_clk_eff;
    logic       rtc_rst_n_sync;
    logic       rtc_toggle_q;
    logic       sync_toggle;
    logic       sync_toggle_d_q;
    logic [2:0] sync_armed_q;

    DitDahAsicClockMux u_rtc_clk_mux (
        .func_clk_i (rtc_clk_i),
        .scan_clk_i (sys_clk_i),
        .test_mode_i(test_mode_i),
        .clk_o      (rtc_clk_eff)
    );

    DitDahAsicResetSync u_rtc_rst_sync (
        .clk_i      (rtc_clk_eff),
        .rst_n_i    (rtc_rst_n_i),
        .test_mode_i(test_mode_i),
        .rst_n_o    (rtc_rst_n_sync)
    );

    always_ff @(posedge rtc_clk_eff or negedge rtc_rst_n_sync) begin
        if (!rtc_rst_n_sync) rtc_toggle_q <= 1'b0;
        else                 rtc_toggle_q <= ~rtc_toggle_q;
    end

    DitDahAsicCdcSync2 #(
        .WIDTH(1)
    ) u_rtc_cdc_sync (
        .clk_i (sys_clk_i),
        .rst_n (sys_rst_n_i),
        .d_i   (rtc_toggle_q),
        .q_o   (sync_toggle)
    );

    // Mask edge detection for 3 sys_clk cycles after sys_rst_n_i release so
    // an independent warm reset never emits a spurious tick when rtc_toggle_q == 1.
    always_ff @(posedge sys_clk_i) begin
        if (!sys_rst_n_i) begin
            sync_toggle_d_q <= 1'b0;
            sync_armed_q    <= 3'b000;
        end else begin
            sync_toggle_d_q <= sync_toggle;
            sync_armed_q    <= {sync_armed_q[1:0], 1'b1};
        end
    end

    assign tick_o = sync_armed_q[2] && (sync_toggle ^ sync_toggle_d_q);
endmodule
