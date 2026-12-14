// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Technology-independent ASIC clock-gating, reset sync, and CDC primitives.
// Replace behavioral bodies with foundry standard cells during physical implementation.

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
