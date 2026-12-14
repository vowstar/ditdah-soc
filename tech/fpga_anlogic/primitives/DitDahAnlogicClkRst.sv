// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Anlogic FPGA clock buffer and reset synchronizer contract.

module DitDahAnlogicClkRst (
    input  logic ref_clk_i,
    input  logic ext_rst_n_i,
    output logic sys_clk_o,
    output logic sys_rst_n_o
);
    assign sys_clk_o = ref_clk_i;

    logic [1:0] rst_sync_q;
    always_ff @(posedge sys_clk_o or negedge ext_rst_n_i) begin
        if (!ext_rst_n_i) rst_sync_q <= 2'b00;
        else              rst_sync_q <= {rst_sync_q[0], 1'b1};
    end

    assign sys_rst_n_o = rst_sync_q[1];
endmodule
