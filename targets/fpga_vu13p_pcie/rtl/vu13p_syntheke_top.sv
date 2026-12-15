// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Thin XCVU13P PCIe board shell for Syntheke-generated DitDahSocVu13p4hRvvStress.
// Connects LVDS 100 MHz clock + MMCM, JTAG-AXI preload demux, 40 MiB UltraRAM,
// and Bank 71 USB-UART to the generated Syntheke SoC top.

`include "DitDahA1AxiPorts.svh"

module vu13p_syntheke_top #(
    parameter int unsigned CPU_CLK_MHZ    = 40,
    parameter int unsigned URAM_MB        = 40,
    parameter int unsigned CASCADE_HEIGHT = 4,
    parameter string       ROM_INIT_FILE  = "bootrom.hex"
) (
    input  logic sys_clk100m_p,
    input  logic sys_clk100m_n,
    input  logic sys_rst_n,

    output logic uart_tx,
    input  logic uart_rx,
    output logic uart_rts_n,
    input  logic uart_cts_n
);
    localparam int ADDR_WIDTH = 34;
    localparam int DATA_WIDTH = 64;
    localparam int ID_WIDTH   = 2;

    logic cpu_clk, soc_rst_n, mmcm_locked;

    DitDahUspClkRst #(
        .CPU_CLK_MHZ(CPU_CLK_MHZ)
    ) u_clk_rst (
        .sys_clk100m_p(sys_clk100m_p),
        .sys_clk100m_n(sys_clk100m_n),
        .cpu_clk_o    (cpu_clk),
        .soc_rst_n_o  (soc_rst_n),
        .mmcm_locked_o(mmcm_locked)
    );

    assign uart_rts_n = 1'b0;

    // JTAG-AXI master + Control Demux
    logic [31:0] jraw_awaddr, jraw_araddr, jmem_awaddr, jmem_araddr;
    logic [3:0]  jraw_awid, jraw_bid, jraw_arid, jraw_rid;
    logic [3:0]  jmem_awid, jmem_bid, jmem_arid, jmem_rid;
    logic [7:0]  jraw_awlen, jraw_arlen, jmem_awlen, jmem_arlen;
    logic [2:0]  jraw_awsize, jraw_arsize, jraw_awprot, jraw_arprot;
    logic [2:0]  jmem_awsize, jmem_arsize, jmem_awprot, jmem_arprot;
    logic [1:0]  jraw_awburst, jraw_arburst, jraw_bresp, jraw_rresp;
    logic [1:0]  jmem_awburst, jmem_arburst, jmem_bresp, jmem_rresp;
    logic        jraw_awlock, jraw_arlock, jraw_awvalid, jraw_awready;
    logic        jmem_awlock, jmem_arlock, jmem_awvalid, jmem_awready;
    logic [3:0]  jraw_awcache, jraw_arcache, jraw_awqos, jraw_arqos;
    logic [3:0]  jmem_awcache, jmem_arcache, jmem_awqos, jmem_arqos;
    logic [63:0] jraw_wdata, jraw_rdata, jmem_wdata, jmem_rdata;
    logic [7:0]  jraw_wstrb, jmem_wstrb;
    logic        jraw_wlast, jraw_wvalid, jraw_wready, jraw_bvalid, jraw_bready;
    logic        jmem_wlast, jmem_wvalid, jmem_wready, jmem_bvalid, jmem_bready;
    logic        jraw_arvalid, jraw_arready, jraw_rlast, jraw_rvalid, jraw_rready;
    logic        jmem_arvalid, jmem_arready, jmem_rlast, jmem_rvalid, jmem_rready;

    logic cpu_rst_release;
    logic status_trap, status_busy, status_sleep;

    jtag_axi_0 u_jtag_axi (
        .aclk(cpu_clk), .aresetn(soc_rst_n),
        .m_axi_awid(jraw_awid), .m_axi_awaddr(jraw_awaddr), .m_axi_awlen(jraw_awlen),
        .m_axi_awsize(jraw_awsize), .m_axi_awburst(jraw_awburst), .m_axi_awlock(jraw_awlock),
        .m_axi_awcache(jraw_awcache), .m_axi_awprot(jraw_awprot), .m_axi_awqos(jraw_awqos),
        .m_axi_awvalid(jraw_awvalid), .m_axi_awready(jraw_awready),
        .m_axi_wdata(jraw_wdata), .m_axi_wstrb(jraw_wstrb), .m_axi_wlast(jraw_wlast),
        .m_axi_wvalid(jraw_wvalid), .m_axi_wready(jraw_wready),
        .m_axi_bid(jraw_bid), .m_axi_bresp(jraw_bresp), .m_axi_bvalid(jraw_bvalid), .m_axi_bready(jraw_bready),
        .m_axi_arid(jraw_arid), .m_axi_araddr(jraw_araddr), .m_axi_arlen(jraw_arlen),
        .m_axi_arsize(jraw_arsize), .m_axi_arburst(jraw_arburst), .m_axi_arlock(jraw_arlock),
        .m_axi_arcache(jraw_arcache), .m_axi_arprot(jraw_arprot), .m_axi_arqos(jraw_arqos),
        .m_axi_arvalid(jraw_arvalid), .m_axi_arready(jraw_arready),
        .m_axi_rid(jraw_rid), .m_axi_rdata(jraw_rdata), .m_axi_rresp(jraw_rresp),
        .m_axi_rlast(jraw_rlast), .m_axi_rvalid(jraw_rvalid), .m_axi_rready(jraw_rready)
    );

    DitDahA1JtagCtrlDemux #(
        .ADDR_WIDTH(32), .DATA_WIDTH(64), .ID_WIDTH(4)
    ) u_jtag_ctrl_demux (
        .clk_i(cpu_clk), .rst_n(soc_rst_n),
        .ddr4_calib_done_i(1'b1),
        .cpu_rst_n_i      (cpu_rst_release),
        .status_trap_i    (status_trap),
        .status_busy_i    (status_busy),
        .status_sleep_i   (status_sleep),
        .cpu_rst_release_o(cpu_rst_release),
        .s_axi_awaddr(jraw_awaddr), .s_axi_awid(jraw_awid), .s_axi_awlen(jraw_awlen),
        .s_axi_awsize(jraw_awsize), .s_axi_awburst(jraw_awburst), .s_axi_awlock(jraw_awlock),
        .s_axi_awcache(jraw_awcache), .s_axi_awprot(jraw_awprot), .s_axi_awqos(jraw_awqos),
        .s_axi_awvalid(jraw_awvalid), .s_axi_awready(jraw_awready),
        .s_axi_wdata(jraw_wdata), .s_axi_wstrb(jraw_wstrb), .s_axi_wlast(jraw_wlast),
        .s_axi_wvalid(jraw_wvalid), .s_axi_wready(jraw_wready),
        .s_axi_bid(jraw_bid), .s_axi_bresp(jraw_bresp), .s_axi_bvalid(jraw_bvalid), .s_axi_bready(jraw_bready),
        .s_axi_araddr(jraw_araddr), .s_axi_arid(jraw_arid), .s_axi_arlen(jraw_arlen),
        .s_axi_arsize(jraw_arsize), .s_axi_arburst(jraw_arburst), .s_axi_arlock(jraw_arlock),
        .s_axi_arcache(jraw_arcache), .s_axi_arprot(jraw_arprot), .s_axi_arqos(jraw_arqos),
        .s_axi_arvalid(jraw_arvalid), .s_axi_arready(jraw_arready),
        .s_axi_rdata(jraw_rdata), .s_axi_rid(jraw_rid), .s_axi_rresp(jraw_rresp),
        .s_axi_rlast(jraw_rlast), .s_axi_rvalid(jraw_rvalid), .s_axi_rready(jraw_rready),
        .m_axi_awaddr(jmem_awaddr), .m_axi_awid(jmem_awid), .m_axi_awlen(jmem_awlen),
        .m_axi_awsize(jmem_awsize), .m_axi_awburst(jmem_awburst), .m_axi_awlock(jmem_awlock),
        .m_axi_awcache(jmem_awcache), .m_axi_awprot(jmem_awprot), .m_axi_awqos(jmem_awqos),
        .m_axi_awvalid(jmem_awvalid), .m_axi_awready(jmem_awready),
        .m_axi_wdata(jmem_wdata), .m_axi_wstrb(jmem_wstrb), .m_axi_wlast(jmem_wlast),
        .m_axi_wvalid(jmem_wvalid), .m_axi_wready(jmem_wready),
        .m_axi_bid(jmem_bid), .m_axi_bresp(jmem_bresp), .m_axi_bvalid(jmem_bvalid), .m_axi_bready(jmem_bready),
        .m_axi_araddr(jmem_araddr), .m_axi_arid(jmem_arid), .m_axi_arlen(jmem_arlen),
        .m_axi_arsize(jmem_arsize), .m_axi_arburst(jmem_arburst), .m_axi_arlock(jmem_arlock),
        .m_axi_arcache(jmem_arcache), .m_axi_arprot(jmem_arprot), .m_axi_arqos(jmem_arqos),
        .m_axi_arvalid(jmem_arvalid), .m_axi_arready(jmem_arready),
        .m_axi_rdata(jmem_rdata), .m_axi_rid(jmem_rid), .m_axi_rresp(jmem_rresp),
        .m_axi_rlast(jmem_rlast), .m_axi_rvalid(jmem_rvalid), .m_axi_rready(jmem_rready)
    );

    // Syntheke-generated SoC external AXI4 memory port
    logic [ADDR_WIDTH-1:0] a1m_awaddr, a1m_araddr;
    logic [ID_WIDTH-1:0]   a1m_awid, a1m_bid, a1m_arid, a1m_rid;
    logic [7:0]            a1m_awlen, a1m_arlen;
    logic [2:0]            a1m_awsize, a1m_arsize, a1m_awprot, a1m_arprot;
    logic [1:0]            a1m_awburst, a1m_arburst, a1m_bresp, a1m_rresp;
    logic                  a1m_awlock, a1m_arlock, a1m_awvalid, a1m_awready;
    logic [3:0]            a1m_awcache, a1m_arcache, a1m_awqos, a1m_arqos;
    logic [3:0]            a1m_awregion, a1m_arregion;
    logic [DATA_WIDTH-1:0] a1m_wdata, a1m_rdata;
    logic [7:0]            a1m_wstrb;
    logic                  a1m_wlast, a1m_wvalid, a1m_wready, a1m_bvalid, a1m_bready;
    logic                  a1m_arvalid, a1m_arready, a1m_rlast, a1m_rvalid, a1m_rready;

    wire soc_reset_high = !(soc_rst_n && cpu_rst_release);

    DitDahSocVu13p4hRvvStress u_soc (
        .clock_clock            (cpu_clk),
        .reset_reset            (soc_reset_high),
        .mem_aw_ready           (a1m_awready),
        .mem_aw_valid           (a1m_awvalid),
        .mem_aw_bits_id         (a1m_awid),
        .mem_aw_bits_addr       (a1m_awaddr),
        .mem_aw_bits_len        (a1m_awlen),
        .mem_aw_bits_size       (a1m_awsize),
        .mem_aw_bits_burst      (a1m_awburst),
        .mem_aw_bits_lock       (a1m_awlock),
        .mem_aw_bits_cache      (a1m_awcache),
        .mem_aw_bits_prot       (a1m_awprot),
        .mem_aw_bits_qos        (a1m_awqos),
        .mem_aw_bits_region     (a1m_awregion),
        .mem_w_ready            (a1m_wready),
        .mem_w_valid            (a1m_wvalid),
        .mem_w_bits_data        (a1m_wdata),
        .mem_w_bits_strb        (a1m_wstrb),
        .mem_w_bits_last        (a1m_wlast),
        .mem_b_ready            (a1m_bready),
        .mem_b_valid            (a1m_bvalid),
        .mem_b_bits_id          (a1m_bid),
        .mem_b_bits_resp        (a1m_bresp),
        .mem_ar_ready           (a1m_arready),
        .mem_ar_valid           (a1m_arvalid),
        .mem_ar_bits_id         (a1m_arid),
        .mem_ar_bits_addr       (a1m_araddr),
        .mem_ar_bits_len        (a1m_arlen),
        .mem_ar_bits_size       (a1m_arsize),
        .mem_ar_bits_burst      (a1m_arburst),
        .mem_ar_bits_lock       (a1m_arlock),
        .mem_ar_bits_cache      (a1m_arcache),
        .mem_ar_bits_prot       (a1m_arprot),
        .mem_ar_bits_qos        (a1m_arqos),
        .mem_ar_bits_region     (a1m_arregion),
        .mem_r_ready            (a1m_rready),
        .mem_r_valid            (a1m_rvalid),
        .mem_r_bits_id          (a1m_rid),
        .mem_r_bits_data        (a1m_rdata),
        .mem_r_bits_resp        (a1m_rresp),
        .mem_r_bits_last        (a1m_rlast),
        .uart0_tx               (uart_tx),
        .uart0_rx               (uart_rx),
        .status_trap            (status_trap),
        .status_busy            (status_busy),
        .status_sleep           (status_sleep)
    );

    // Split A1 mem_* reads between BootROM (addr[31]==0, 0x0001_0000) and URAM (addr[31]==1, 0x8000_0000).
    // Writes target URAM during CPU run (sel_a1==1) or JTAG preload (sel_a1==0).
    wire sel_a1 = cpu_rst_release;
    wire soc_ar_is_rom = sel_a1 && !a1m_araddr[31];

    logic        rom_arvalid, rom_arready, rom_rvalid, rom_rready, rom_rlast;
    logic [3:0]  rom_arid, rom_rid;
    logic [31:0] rom_araddr;
    logic [7:0]  rom_arlen;
    logic [2:0]  rom_arsize, rom_arprot;
    logic [1:0]  rom_arburst, rom_rresp;
    logic [63:0] rom_rdata;
    logic        rom_r_inflight;

    always_ff @(posedge cpu_clk) begin
        if (soc_reset_high) rom_r_inflight <= 1'b0;
        else if (rom_arvalid && rom_arready) rom_r_inflight <= 1'b1;
        else if (rom_rvalid && rom_rready && rom_rlast) rom_r_inflight <= 1'b0;
    end

    DitDahA1BootRom #(
        .ADDR_WIDTH   (32),
        .DATA_WIDTH   (64),
        .ID_WIDTH     (4),
        .ROM_INIT_FILE(ROM_INIT_FILE)
    ) u_bootrom (
        .clk_i        (cpu_clk),
        .rst_n        (soc_rst_n),
        .s_axi_awvalid(1'b0),
        .s_axi_awready(),
        .s_axi_awid   (4'd0),
        .s_axi_awaddr (32'd0),
        .s_axi_awlen  (8'd0),
        .s_axi_awsize (3'd3),
        .s_axi_awburst(2'd1),
        .s_axi_awlock (1'b0),
        .s_axi_awcache(4'd0),
        .s_axi_awprot (3'd0),
        .s_axi_awqos  (4'd0),
        .s_axi_wvalid (1'b0),
        .s_axi_wready (),
        .s_axi_wdata  (64'd0),
        .s_axi_wstrb  (8'd0),
        .s_axi_wlast  (1'b1),
        .s_axi_bvalid (),
        .s_axi_bready (1'b1),
        .s_axi_bid    (),
        .s_axi_bresp  (),
        .s_axi_arvalid(rom_arvalid),
        .s_axi_arready(rom_arready),
        .s_axi_arid   (rom_arid),
        .s_axi_araddr (rom_araddr),
        .s_axi_arlen  (rom_arlen),
        .s_axi_arsize (rom_arsize),
        .s_axi_arburst(rom_arburst),
        .s_axi_arlock (1'b0),
        .s_axi_arcache(4'd0),
        .s_axi_arprot (rom_arprot),
        .s_axi_arqos  (4'd0),
        .s_axi_rvalid (rom_rvalid),
        .s_axi_rready (rom_rready),
        .s_axi_rid    (rom_rid),
        .s_axi_rdata  (rom_rdata),
        .s_axi_rresp  (rom_rresp),
        .s_axi_rlast  (rom_rlast)
    );

    // Map 0x0001_0000..0x0001_3FFF -> 0x0000_1000..0x0000_4FFF for DitDahA1BootRom.
    assign rom_arvalid = sel_a1 && a1m_arvalid && soc_ar_is_rom && !rom_r_inflight;
    assign rom_arid    = {2'd0, a1m_arid};
    assign rom_araddr  = {16'h0000, 2'b00, a1m_araddr[13:0]} + 32'h0000_1000;
    assign rom_arlen   = a1m_arlen;
    assign rom_arsize  = a1m_arsize;
    assign rom_arburst = a1m_arburst;
    assign rom_arprot  = a1m_arprot;
    assign rom_rready  = sel_a1 && rom_r_inflight && a1m_rready;

    logic [31:0] uram_awaddr, uram_araddr;
    logic [3:0]  uram_awid, uram_bid, uram_arid, uram_rid;
    logic [7:0]  uram_awlen, uram_arlen;
    logic [2:0]  uram_awsize, uram_arsize, uram_awprot, uram_arprot;
    logic [1:0]  uram_awburst, uram_arburst, uram_bresp, uram_rresp;
    logic        uram_awlock, uram_arlock;
    logic [3:0]  uram_awcache, uram_arcache, uram_awqos, uram_arqos;
    logic        uram_awvalid, uram_awready, uram_wlast, uram_wvalid, uram_wready;
    logic [63:0] uram_wdata, uram_rdata;
    logic [7:0]  uram_wstrb;
    logic        uram_bvalid, uram_bready, uram_arvalid, uram_arready, uram_rlast, uram_rvalid, uram_rready;

    assign uram_awaddr  = (sel_a1 ? a1m_awaddr[31:0] : jmem_awaddr) - 32'h8000_0000;
    assign uram_awid    = sel_a1 ? {2'd0, a1m_awid}  : jmem_awid;
    assign uram_awlen   = sel_a1 ? a1m_awlen         : jmem_awlen;
    assign uram_awsize  = sel_a1 ? a1m_awsize        : jmem_awsize;
    assign uram_awburst = sel_a1 ? a1m_awburst       : jmem_awburst;
    assign uram_awlock  = sel_a1 ? a1m_awlock        : jmem_awlock;
    assign uram_awcache = sel_a1 ? a1m_awcache       : jmem_awcache;
    assign uram_awprot  = sel_a1 ? a1m_awprot        : jmem_awprot;
    assign uram_awqos   = sel_a1 ? a1m_awqos         : jmem_awqos;
    assign uram_awvalid = sel_a1 ? a1m_awvalid       : jmem_awvalid;
    assign a1m_awready  = sel_a1 && uram_awready;
    assign jmem_awready = !sel_a1 && uram_awready;

    assign uram_wdata   = sel_a1 ? a1m_wdata         : jmem_wdata;
    assign uram_wstrb   = sel_a1 ? a1m_wstrb         : jmem_wstrb;
    assign uram_wlast   = sel_a1 ? a1m_wlast         : jmem_wlast;
    assign uram_wvalid  = sel_a1 ? a1m_wvalid        : jmem_wvalid;
    assign a1m_wready   = sel_a1 && uram_wready;
    assign jmem_wready  = !sel_a1 && uram_wready;

    assign a1m_bid      = uram_bid[ID_WIDTH-1:0];
    assign a1m_bresp    = uram_bresp;
    assign a1m_bvalid   = sel_a1 && uram_bvalid;
    assign jmem_bid     = uram_bid;
    assign jmem_bresp   = uram_bresp;
    assign jmem_bvalid  = !sel_a1 && uram_bvalid;
    assign uram_bready  = sel_a1 ? a1m_bready        : jmem_bready;

    assign uram_araddr  = (sel_a1 ? a1m_araddr[31:0] : jmem_araddr) - 32'h8000_0000;
    assign uram_arid    = sel_a1 ? {2'd0, a1m_arid}  : jmem_arid;
    assign uram_arlen   = sel_a1 ? a1m_arlen         : jmem_arlen;
    assign uram_arsize  = sel_a1 ? a1m_arsize        : jmem_arsize;
    assign uram_arburst = sel_a1 ? a1m_arburst       : jmem_arburst;
    assign uram_arlock  = sel_a1 ? a1m_arlock        : jmem_arlock;
    assign uram_arcache = sel_a1 ? a1m_arcache       : jmem_arcache;
    assign uram_arprot  = sel_a1 ? a1m_arprot        : jmem_arprot;
    assign uram_arqos   = sel_a1 ? a1m_arqos         : jmem_arqos;
    assign uram_arvalid = sel_a1 ? (a1m_arvalid && !soc_ar_is_rom && !rom_r_inflight) : jmem_arvalid;
    assign a1m_arready  = sel_a1 && !rom_r_inflight && (soc_ar_is_rom ? rom_arready : uram_arready);
    assign jmem_arready = !sel_a1 && uram_arready;

    assign a1m_rdata    = rom_r_inflight ? rom_rdata : uram_rdata;
    assign a1m_rid      = rom_r_inflight ? rom_rid[ID_WIDTH-1:0] : uram_rid[ID_WIDTH-1:0];
    assign a1m_rresp    = rom_r_inflight ? rom_rresp : uram_rresp;
    assign a1m_rlast    = rom_r_inflight ? rom_rlast : uram_rlast;
    assign a1m_rvalid   = sel_a1 && (rom_r_inflight ? rom_rvalid : uram_rvalid);
    assign jmem_rdata   = uram_rdata;
    assign jmem_rid     = uram_rid;
    assign jmem_rresp   = uram_rresp;
    assign jmem_rlast   = uram_rlast;
    assign jmem_rvalid  = !sel_a1 && uram_rvalid;
    assign uram_rready  = sel_a1 ? (!rom_r_inflight && a1m_rready) : jmem_rready;

    DitDahA1AxiUram #(
        .ADDR_WIDTH    (32),
        .DATA_WIDTH    (64),
        .ID_WIDTH      (4),
        .NUM_BANKS     (URAM_MB),
        .NUM_SLRS      (4),
        .BANK_ADDR_W   (17),
        .CASCADE_HEIGHT(CASCADE_HEIGHT)
    ) u_uram (
        .clk_i(cpu_clk),
        .rst_n(soc_rst_n),
        `DITDAH_AXI_CONNECT(uram)
    );

    logic unused_pins;
    assign unused_pins = ^{
        sys_rst_n, uart_cts_n, mmcm_locked,
        a1m_awregion, a1m_arregion,
        a1m_awaddr[ADDR_WIDTH-1:32], a1m_araddr[ADDR_WIDTH-1:32],
        rom_rid[3:ID_WIDTH]
    };
endmodule
