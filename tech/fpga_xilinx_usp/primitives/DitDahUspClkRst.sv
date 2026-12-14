// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// UltraScale+ 100 MHz LVDS clock input, MMCME4_BASE divider, and POR reset synchronizer.

module DitDahUspClkRst #(
    parameter int unsigned CPU_CLK_MHZ = 40
) (
    input  logic sys_clk100m_p,
    input  logic sys_clk100m_n,
    output logic cpu_clk_o,
    output logic soc_rst_n_o,
    output logic mmcm_locked_o
);
    localparam real CPU_MMCM_DIV = 1200.0 / real'(CPU_CLK_MHZ);

    logic sys_clk_ibuf, mmcm_fb_raw, mmcm_fb, cpu_clk_raw, cpu_clk, mmcm_locked;

    IBUFDS #(
        .DIFF_TERM ("TRUE"),
        .IOSTANDARD("LVDS")
    ) u_ibufds (
        .I (sys_clk100m_p),
        .IB(sys_clk100m_n),
        .O (sys_clk_ibuf)
    );

    MMCME4_BASE #(
        .BANDWIDTH       ("OPTIMIZED"),
        .CLKFBOUT_MULT_F (12.0),
        .CLKIN1_PERIOD   (10.000),
        .CLKOUT0_DIVIDE_F(CPU_MMCM_DIV),
        .DIVCLK_DIVIDE   (1),
        .STARTUP_WAIT    ("FALSE")
    ) u_mmcm (
        .CLKIN1   (sys_clk_ibuf),
        .CLKFBIN  (mmcm_fb),
        .CLKFBOUT (mmcm_fb_raw),
        .CLKOUT0  (cpu_clk_raw),
        .LOCKED   (mmcm_locked),
        .PWRDWN   (1'b0),
        .RST      (1'b0),
        .CLKFBOUTB(), .CLKOUT0B(), .CLKOUT1(), .CLKOUT1B(),
        .CLKOUT2  (), .CLKOUT2B(), .CLKOUT3(), .CLKOUT3B(),
        .CLKOUT4  (), .CLKOUT5 (), .CLKOUT6()
    );

    BUFG u_fb_bufg  (.I(mmcm_fb_raw), .O(mmcm_fb));
    BUFG u_clk_bufg (.I(cpu_clk_raw), .O(cpu_clk));

    (* ASYNC_REG = "TRUE" *) logic lock_s1, lock_s2;
    always_ff @(posedge cpu_clk or negedge mmcm_locked) begin
        if (!mmcm_locked) begin
            lock_s1 <= 1'b0;
            lock_s2 <= 1'b0;
        end else begin
            lock_s1 <= 1'b1;
            lock_s2 <= lock_s1;
        end
    end

    logic [15:0] por_cnt;
    always_ff @(posedge cpu_clk) begin
        if (!lock_s2)               por_cnt <= 16'd0;
        else if (por_cnt != 16'hffff) por_cnt <= por_cnt + 16'd1;
    end

    assign cpu_clk_o     = cpu_clk;
    assign mmcm_locked_o = mmcm_locked;
    assign soc_rst_n_o   = lock_s2 && (por_cnt == 16'hffff);
endmodule
