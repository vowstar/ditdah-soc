// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// MPW ASIC top-level shell wrapping Syntheke-generated DitDahSocHeteroA1E1E2
// with IEEE 1149.1 multi-core JTAG daisy-chain (A1 -> E1 -> E2), cold/warm
// reset sync, DFT clock muxes, per-core ICG clock gating, RTC NRZ sync,
// bring-up straps, and per-domain status pads.

module DitDahMpWTopTemplate #(
    parameter int ADDR_WIDTH = 34,
    parameter int DATA_WIDTH = 64,
    parameter int ID_WIDTH   = 2
) (
    input  logic                    pad_clk_i,
    input  logic                    pad_por_rst_n_i,
    input  logic                    pad_sys_rst_n_i,
    input  logic                    pad_rtc_clk_i,
    input  logic                    pad_rtc_sel_i,

    input  logic                    pad_test_mode_i,
    input  logic                    pad_scan_en_i,
    input  logic                    pad_cg_bypass_i,

    input  logic                    pad_boot_sel_i,
    input  logic                    pad_resethaltreq_i,
    input  logic                    pad_nmi_i,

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
    output logic                    pad_jtag_tdo_en_o,

    output logic [2:0]              pad_halted_o,
    output logic [2:0]              pad_sleep_o,
    output logic [2:0]              pad_err_o,
    output logic [2:0]              pad_trap_o,
    output logic [2:0]              pad_busy_o
);
    logic por_rst_n;
    logic sys_rst_n;
    logic core_warm_rst_n;
    logic jtag_tck_eff;
    logic jtag_trst_n_eff;
    logic rtc_tick;
    logic icg_te;

    logic [3:0] bringup_sync;
    logic       boot_sel_sync;
    logic       rtc_sel_sync;
    logic       resethaltreq_sync;
    logic       nmi_sync;
    logic [2:0] por_strap_pipe_q;
    logic       strap_capture_en;
    logic       strap_settled;
    logic       boot_sel_q;

    logic a1_qreqn_q;
    logic a1_qacceptn;
    logic a1_qdeny;
    logic a1_qactive;
    logic a1_clock_gate_en;

    logic a1_clk_en, e1_clk_en, e2_clk_en;
    logic a1_gclk, e1_gclk, e2_gclk;

    logic a1_jtag_tdo, a1_jtag_tdo_en;
    logic e1_jtag_tdo, e1_jtag_tdo_en;
    logic e2_jtag_tdo_en;

    logic a1_trap, a1_busy, a1_sleep, a1_halted, a1_err;
    logic e1_trap, e1_busy, e1_sleep, e1_irq_pending, e1_halted, e1_err, e1_debug_wake;
    logic e2_trap, e2_busy, e2_sleep, e2_halted, e2_err, e2_debug_wake;

    DitDahAsicResetSync u_por_rst_sync (
        .clk_i      (pad_clk_i),
        .rst_n_i    (pad_por_rst_n_i),
        .test_mode_i(pad_test_mode_i),
        .rst_n_o    (por_rst_n)
    );

    DitDahAsicResetSync u_sys_rst_sync (
        .clk_i      (pad_clk_i),
        .rst_n_i    (pad_sys_rst_n_i),
        .test_mode_i(pad_test_mode_i),
        .rst_n_o    (sys_rst_n)
    );

    DitDahAsicClockMux u_jtag_tck_mux (
        .func_clk_i (pad_jtag_tck_i),
        .scan_clk_i (pad_clk_i),
        .test_mode_i(pad_test_mode_i),
        .clk_o      (jtag_tck_eff)
    );

    assign jtag_trst_n_eff = pad_test_mode_i ? pad_por_rst_n_i : (pad_jtag_trst_n_i && por_rst_n);

    DitDahAsicRtcTickSync u_rtc_tick_sync (
        .sys_clk_i  (pad_clk_i),
        .sys_rst_n_i(por_rst_n),
        .rtc_clk_i  (pad_rtc_clk_i),
        .rtc_rst_n_i(pad_por_rst_n_i),
        .test_mode_i(pad_test_mode_i),
        .tick_o     (rtc_tick)
    );

    DitDahAsicCdcSync2 #(
        .WIDTH(4)
    ) u_bringup_sync (
        .clk_i(pad_clk_i),
        .rst_n(por_rst_n),
        .d_i  ({pad_boot_sel_i, pad_rtc_sel_i, pad_resethaltreq_i, pad_nmi_i}),
        .q_o  (bringup_sync)
    );

    assign {boot_sel_sync, rtc_sel_sync, resethaltreq_sync, nmi_sync} = bringup_sync;
    assign strap_capture_en = por_strap_pipe_q[1] && !por_strap_pipe_q[2];
    assign strap_settled    = por_strap_pipe_q[2];

    // Hold core warm reset until the 2-FF bring-up strap synchronizer settles after cold POR
    // so boot_sel_q and resethaltreq_sync are valid before A1/E1/E2 exit reset.
    assign core_warm_rst_n = pad_test_mode_i ? pad_sys_rst_n_i : (sys_rst_n && strap_settled);

    always_ff @(posedge pad_clk_i) begin
        if (!por_rst_n) begin
            por_strap_pipe_q <= 3'b000;
            boot_sel_q       <= 1'b0;
        end else begin
            por_strap_pipe_q <= {por_strap_pipe_q[1:0], 1'b1};
            if (strap_capture_en) begin
                boot_sel_q <= boot_sel_sync;
            end
        end
    end

    assign icg_te = pad_scan_en_i || pad_test_mode_i || pad_cg_bypass_i;

    // 4-phase Q-Channel host controller for A1:
    // Enter Q_STOPPED when A1 reports !qactive; exit on qactive, qdeny, DFT/bypass, or warm reset.
    always_ff @(posedge pad_clk_i) begin
        if (!por_rst_n) begin
            a1_qreqn_q <= 1'b1;
        end else if (a1_qreqn_q) begin
            if (a1_qacceptn && !a1_qdeny && !a1_qactive && !icg_te && core_warm_rst_n) begin
                a1_qreqn_q <= 1'b0;
            end
        end else begin
            if (a1_qdeny || (!a1_qacceptn && (a1_qactive || icg_te || !core_warm_rst_n))) begin
                a1_qreqn_q <= 1'b1;
            end
        end
    end

    assign a1_clk_en = !a1_clock_gate_en || !core_warm_rst_n;
    assign e1_clk_en = !e1_sleep || e1_debug_wake || e1_irq_pending || !core_warm_rst_n;
    assign e2_clk_en = !e2_sleep || e2_debug_wake || !core_warm_rst_n;

    DitDahAsicIcg u_a1_icg (
        .clk_i    (pad_clk_i),
        .en_i     (a1_clk_en),
        .test_en_i(icg_te),
        .gclk_o   (a1_gclk)
    );

    DitDahAsicIcg u_e1_icg (
        .clk_i    (pad_clk_i),
        .en_i     (e1_clk_en),
        .test_en_i(icg_te),
        .gclk_o   (e1_gclk)
    );

    DitDahAsicIcg u_e2_icg (
        .clk_i    (pad_clk_i),
        .en_i     (e2_clk_en),
        .test_en_i(icg_te),
        .gclk_o   (e2_gclk)
    );

    DitDahSocHeteroA1E1E2 u_soc (
        .clock_clock            (pad_clk_i),
        .a1Clock_clock          (a1_gclk),
        .e1Clock_clock          (e1_gclk),
        .e2Clock_clock          (e2_gclk),
        .reset_reset            (!por_rst_n),
        .warmReset_reset        (!core_warm_rst_n),
        .rtcTick_tick           (rtc_tick),
        .dft_testMode           (pad_test_mode_i),
        .dft_scanEnable         (pad_scan_en_i),
        .dft_clockBypass        (pad_cg_bypass_i),
        .bringup_bootSel        (boot_sel_q),
        .bringup_rtcSel         (rtc_sel_sync),
        .bringup_resethaltreq   (resethaltreq_sync),
        .bringup_nmi            (nmi_sync),
        .a1Power_qreqn          (a1_qreqn_q),
        .a1Power_qacceptn       (a1_qacceptn),
        .a1Power_qdeny          (a1_qdeny),
        .a1Power_qactive        (a1_qactive),
        .a1Power_clockGateEn    (a1_clock_gate_en),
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
        .a1Jtag_tck             (jtag_tck_eff),
        .a1Jtag_trstN           (jtag_trst_n_eff),
        .a1Jtag_tms             (pad_jtag_tms_i),
        .a1Jtag_tdi             (pad_jtag_tdi_i),
        .a1Jtag_tdo             (a1_jtag_tdo),
        .a1Jtag_tdoEnable       (a1_jtag_tdo_en),
        .e1Jtag_tck             (jtag_tck_eff),
        .e1Jtag_trstN           (jtag_trst_n_eff),
        .e1Jtag_tms             (pad_jtag_tms_i),
        .e1Jtag_tdi             (a1_jtag_tdo),
        .e1Jtag_tdo             (e1_jtag_tdo),
        .e1Jtag_tdoEnable       (e1_jtag_tdo_en),
        .e2Jtag_tck             (jtag_tck_eff),
        .e2Jtag_trstN           (jtag_trst_n_eff),
        .e2Jtag_tms             (pad_jtag_tms_i),
        .e2Jtag_tdi             (e1_jtag_tdo),
        .e2Jtag_tdo             (pad_jtag_tdo_o),
        .e2Jtag_tdoEnable       (e2_jtag_tdo_en),
        .a1Status_trap          (a1_trap),
        .a1Status_busy          (a1_busy),
        .a1Status_sleep         (a1_sleep),
        .a1Status_halted        (a1_halted),
        .a1Status_err           (a1_err),
        .e1Status_trap          (e1_trap),
        .e1Status_busy          (e1_busy),
        .e1Status_sleep         (e1_sleep),
        .e1Status_irqPending    (e1_irq_pending),
        .e1Status_halted        (e1_halted),
        .e1Status_err           (e1_err),
        .e1Status_debugWake     (e1_debug_wake),
        .e2Status_trap          (e2_trap),
        .e2Status_busy          (e2_busy),
        .e2Status_sleep         (e2_sleep),
        .e2Status_halted        (e2_halted),
        .e2Status_err           (e2_err),
        .e2Status_debugWake     (e2_debug_wake)
    );

    assign pad_jtag_tdo_en_o = a1_jtag_tdo_en || e1_jtag_tdo_en || e2_jtag_tdo_en;
    assign pad_halted_o      = {e2_halted, e1_halted, a1_halted};
    assign pad_sleep_o       = {e2_sleep,  e1_sleep,  a1_sleep};
    assign pad_err_o         = {e2_err,    e1_err,    a1_err};
    assign pad_trap_o        = {e2_trap,   e1_trap,   a1_trap};
    assign pad_busy_o        = {e2_busy,   e1_busy,   a1_busy};
endmodule
