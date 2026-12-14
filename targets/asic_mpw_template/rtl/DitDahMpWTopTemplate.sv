// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Clean MPW ASIC top-level shell template wrapping Syntheke-generated
// DitDahSocHeteroA1E1E2 and technology-independent reset primitives.

module DitDahMpWTopTemplate #(
    parameter int ADDR_WIDTH = 34,
    parameter int DATA_WIDTH = 64,
    parameter int ID_WIDTH   = 2
) (
    input  logic                    pad_clk_i,
    input  logic                    pad_rst_n_i,
    input  logic                    pad_test_mode_i,

    output logic [ADDR_WIDTH-1:0]   pad_mem_awaddr,
    output logic [ID_WIDTH-1:0]     pad_mem_awid,
    output logic [7:0]              pad_mem_awlen,
    output logic [2:0]              pad_mem_awsize,
    output logic [1:0]              pad_mem_awburst,
    output logic                    pad_mem_awlock,
    output logic [3:0]              pad_mem_awcache,
    output logic [2:0]              pad_mem_awprot,
    output logic [3:0]              pad_mem_awqos,
    output logic [3:0]              pad_mem_awregion,
    output logic                    pad_mem_awvalid,
    input  logic                    pad_mem_awready,
    output logic [DATA_WIDTH-1:0]   pad_mem_wdata,
    output logic [DATA_WIDTH/8-1:0] pad_mem_wstrb,
    output logic                    pad_mem_wlast,
    output logic                    pad_mem_wvalid,
    input  logic                    pad_mem_wready,
    input  logic [ID_WIDTH-1:0]     pad_mem_bid,
    input  logic [1:0]              pad_mem_bresp,
    input  logic                    pad_mem_bvalid,
    output logic                    pad_mem_bready,
    output logic [ADDR_WIDTH-1:0]   pad_mem_araddr,
    output logic [ID_WIDTH-1:0]     pad_mem_arid,
    output logic [7:0]              pad_mem_arlen,
    output logic [2:0]              pad_mem_arsize,
    output logic [1:0]              pad_mem_arburst,
    output logic                    pad_mem_arlock,
    output logic [3:0]              pad_mem_arcache,
    output logic [2:0]              pad_mem_arprot,
    output logic [3:0]              pad_mem_arqos,
    output logic [3:0]              pad_mem_arregion,
    output logic                    pad_mem_arvalid,
    input  logic                    pad_mem_arready,
    input  logic [DATA_WIDTH-1:0]   pad_mem_rdata,
    input  logic [ID_WIDTH-1:0]     pad_mem_rid,
    input  logic [1:0]              pad_mem_rresp,
    input  logic                    pad_mem_rlast,
    input  logic                    pad_mem_rvalid,
    output logic                    pad_mem_rready,

    input  logic                    pad_uart0_rxd_i,
    output logic                    pad_uart0_txd_o,
    input  logic                    pad_uart1_rxd_i,
    output logic                    pad_uart1_txd_o,
    input  logic                    pad_uart2_rxd_i,
    output logic                    pad_uart2_txd_o,

    input  logic                    pad_jtag_tck_i,
    input  logic                    pad_jtag_trst_n_i,
    input  logic                    pad_jtag_tms_i,
    input  logic                    pad_jtag_tdi_i,
    output logic                    pad_jtag_tdo_o,
    output logic                    pad_jtag_tdo_en_o
);
    logic core_rst_n;
    logic a1_trap, a1_busy, a1_sleep;
    logic e1_trap, e1_busy, e1_sleep, e1_irq_pending;
    logic e2_trap, e2_busy, e2_sleep;

    DitDahAsicResetSync u_rst_sync (
        .clk_i      (pad_clk_i),
        .rst_n_i    (pad_rst_n_i),
        .test_mode_i(pad_test_mode_i),
        .rst_n_o    (core_rst_n)
    );

    DitDahSocHeteroA1E1E2 u_soc (
        .clock_clock            (pad_clk_i),
        .reset_reset            (!core_rst_n),
        .mem_aw_ready           (pad_mem_awready),
        .mem_aw_valid           (pad_mem_awvalid),
        .mem_aw_bits_id         (pad_mem_awid),
        .mem_aw_bits_addr       (pad_mem_awaddr),
        .mem_aw_bits_len        (pad_mem_awlen),
        .mem_aw_bits_size       (pad_mem_awsize),
        .mem_aw_bits_burst      (pad_mem_awburst),
        .mem_aw_bits_lock       (pad_mem_awlock),
        .mem_aw_bits_cache      (pad_mem_awcache),
        .mem_aw_bits_prot       (pad_mem_awprot),
        .mem_aw_bits_qos        (pad_mem_awqos),
        .mem_aw_bits_region     (pad_mem_awregion),
        .mem_w_ready            (pad_mem_wready),
        .mem_w_valid            (pad_mem_wvalid),
        .mem_w_bits_data        (pad_mem_wdata),
        .mem_w_bits_strb        (pad_mem_wstrb),
        .mem_w_bits_last        (pad_mem_wlast),
        .mem_b_ready            (pad_mem_bready),
        .mem_b_valid            (pad_mem_bvalid),
        .mem_b_bits_id          (pad_mem_bid),
        .mem_b_bits_resp        (pad_mem_bresp),
        .mem_ar_ready           (pad_mem_arready),
        .mem_ar_valid           (pad_mem_arvalid),
        .mem_ar_bits_id         (pad_mem_arid),
        .mem_ar_bits_addr       (pad_mem_araddr),
        .mem_ar_bits_len        (pad_mem_arlen),
        .mem_ar_bits_size       (pad_mem_arsize),
        .mem_ar_bits_burst      (pad_mem_arburst),
        .mem_ar_bits_lock       (pad_mem_arlock),
        .mem_ar_bits_cache      (pad_mem_arcache),
        .mem_ar_bits_prot       (pad_mem_arprot),
        .mem_ar_bits_qos        (pad_mem_arqos),
        .mem_ar_bits_region     (pad_mem_arregion),
        .mem_r_ready            (pad_mem_rready),
        .mem_r_valid            (pad_mem_rvalid),
        .mem_r_bits_id          (pad_mem_rid),
        .mem_r_bits_data        (pad_mem_rdata),
        .mem_r_bits_resp        (pad_mem_rresp),
        .mem_r_bits_last        (pad_mem_rlast),
        .uart0_tx               (pad_uart0_txd_o),
        .uart0_rx               (pad_uart0_rxd_i),
        .uart1_tx               (pad_uart1_txd_o),
        .uart1_rx               (pad_uart1_rxd_i),
        .uart2_tx               (pad_uart2_txd_o),
        .uart2_rx               (pad_uart2_rxd_i),
        .e1Jtag_tck             (pad_jtag_tck_i),
        .e1Jtag_trstN           (pad_jtag_trst_n_i),
        .e1Jtag_tms             (pad_jtag_tms_i),
        .e1Jtag_tdi             (pad_jtag_tdi_i),
        .e1Jtag_tdo             (pad_jtag_tdo_o),
        .e1Jtag_tdoEnable       (pad_jtag_tdo_en_o),
        .a1Status_trap          (a1_trap),
        .a1Status_busy          (a1_busy),
        .a1Status_sleep         (a1_sleep),
        .e1Status_trap          (e1_trap),
        .e1Status_busy          (e1_busy),
        .e1Status_sleep         (e1_sleep),
        .e1Status_irqPending    (e1_irq_pending),
        .e2Status_trap          (e2_trap),
        .e2Status_busy          (e2_busy),
        .e2Status_sleep         (e2_sleep)
    );

    logic unused_status;
    assign unused_status = ^{
        a1_trap, a1_busy, a1_sleep,
        e1_trap, e1_busy, e1_sleep, e1_irq_pending,
        e2_trap, e2_busy, e2_sleep
    };
endmodule
