// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT

`ifndef DITDAH_A1_AXI_PORTS_SVH
`define DITDAH_A1_AXI_PORTS_SVH

`define DITDAH_AXI_PORTS(P, FWD, REV) \
    FWD logic [ADDR_WIDTH-1:0] P``_awaddr, \
    FWD logic [ID_WIDTH-1:0] P``_awid, \
    FWD logic [8-1:0] P``_awlen, \
    FWD logic [3-1:0] P``_awsize, \
    FWD logic [2-1:0] P``_awburst, \
    FWD logic P``_awlock, \
    FWD logic [4-1:0] P``_awcache, \
    FWD logic [3-1:0] P``_awprot, \
    FWD logic [4-1:0] P``_awqos, \
    FWD logic P``_awvalid, \
    REV logic P``_awready, \
    FWD logic [DATA_WIDTH-1:0] P``_wdata, \
    FWD logic [DATA_WIDTH/8-1:0] P``_wstrb, \
    FWD logic P``_wlast, \
    FWD logic P``_wvalid, \
    REV logic P``_wready, \
    REV logic [ID_WIDTH-1:0] P``_bid, \
    REV logic [2-1:0] P``_bresp, \
    REV logic P``_bvalid, \
    FWD logic P``_bready, \
    FWD logic [ADDR_WIDTH-1:0] P``_araddr, \
    FWD logic [ID_WIDTH-1:0] P``_arid, \
    FWD logic [8-1:0] P``_arlen, \
    FWD logic [3-1:0] P``_arsize, \
    FWD logic [2-1:0] P``_arburst, \
    FWD logic P``_arlock, \
    FWD logic [4-1:0] P``_arcache, \
    FWD logic [3-1:0] P``_arprot, \
    FWD logic [4-1:0] P``_arqos, \
    FWD logic P``_arvalid, \
    REV logic P``_arready, \
    REV logic [DATA_WIDTH-1:0] P``_rdata, \
    REV logic [ID_WIDTH-1:0] P``_rid, \
    REV logic [2-1:0] P``_rresp, \
    REV logic P``_rlast, \
    REV logic P``_rvalid, \
    FWD logic P``_rready

`define DITDAH_AXI_CONNECT(P) \
    .s_axi_awaddr(P``_awaddr), \
    .s_axi_awid(P``_awid), \
    .s_axi_awlen(P``_awlen), \
    .s_axi_awsize(P``_awsize), \
    .s_axi_awburst(P``_awburst), \
    .s_axi_awlock(P``_awlock), \
    .s_axi_awcache(P``_awcache), \
    .s_axi_awprot(P``_awprot), \
    .s_axi_awqos(P``_awqos), \
    .s_axi_awvalid(P``_awvalid), \
    .s_axi_awready(P``_awready), \
    .s_axi_wdata(P``_wdata), \
    .s_axi_wstrb(P``_wstrb), \
    .s_axi_wlast(P``_wlast), \
    .s_axi_wvalid(P``_wvalid), \
    .s_axi_wready(P``_wready), \
    .s_axi_bid(P``_bid), \
    .s_axi_bresp(P``_bresp), \
    .s_axi_bvalid(P``_bvalid), \
    .s_axi_bready(P``_bready), \
    .s_axi_araddr(P``_araddr), \
    .s_axi_arid(P``_arid), \
    .s_axi_arlen(P``_arlen), \
    .s_axi_arsize(P``_arsize), \
    .s_axi_arburst(P``_arburst), \
    .s_axi_arlock(P``_arlock), \
    .s_axi_arcache(P``_arcache), \
    .s_axi_arprot(P``_arprot), \
    .s_axi_arqos(P``_arqos), \
    .s_axi_arvalid(P``_arvalid), \
    .s_axi_arready(P``_arready), \
    .s_axi_rdata(P``_rdata), \
    .s_axi_rid(P``_rid), \
    .s_axi_rresp(P``_rresp), \
    .s_axi_rlast(P``_rlast), \
    .s_axi_rvalid(P``_rvalid), \
    .s_axi_rready(P``_rready)

`endif
