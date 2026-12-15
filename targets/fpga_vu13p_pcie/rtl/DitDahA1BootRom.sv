// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT

`include "DitDahA1AxiPorts.svh"

module DitDahA1BootRom #(
    parameter int ADDR_WIDTH = 56,
    parameter int DATA_WIDTH = 64,
    parameter int ID_WIDTH = 4,
    parameter string ROM_INIT_FILE = "bootrom.hex"
) (
    input logic clk_i,
    input logic rst_n,
    `DITDAH_AXI_PORTS(s_axi, input, output)
);
    localparam int BUS_SHIFT = $clog2(DATA_WIDTH / 8);
    localparam int ROM_BYTES = 16384;
    localparam int ROM_LINES = ROM_BYTES / (DATA_WIDTH / 8);
    localparam logic [ADDR_WIDTH-1:0] BASE_ADDR = ADDR_WIDTH'('h1000);

    logic rd_en;
    logic [ADDR_WIDTH-1:0] rd_addr, rom_offset;
    logic [DATA_WIDTH-1:0] rd_data;
    logic unused_wr_en;
    logic [ADDR_WIDTH-1:0] unused_wr_addr;
    logic [DATA_WIDTH-1:0] unused_wr_data;
    logic [DATA_WIDTH/8-1:0] unused_wr_strb;

    (* rom_style = "block" *) logic [DATA_WIDTH-1:0] rom [0:ROM_LINES-1];

    initial $readmemh(ROM_INIT_FILE, rom, 0, ROM_LINES-1);

    assign rom_offset = rd_addr - BASE_ADDR;
    logic unused_offset;
    assign unused_offset = ^{rom_offset[ADDR_WIDTH-1:14], rom_offset[BUS_SHIFT-1:0]};

    always_ff @(posedge clk_i)
        if (rd_en) rd_data <= rom[rom_offset[13:BUS_SHIFT]];

    DitDahA1AxiEndpoint #(
        .ADDR_WIDTH(ADDR_WIDTH), .DATA_WIDTH(DATA_WIDTH), .ID_WIDTH(ID_WIDTH),
        .BASE_ADDR(BASE_ADDR), .WINDOW_BYTES(ROM_BYTES), .READ_ONLY(1), .READ_BURSTS(1),
        .ACCESS_SIZES((8'h02 << BUS_SHIFT) - 1'b1)
    ) endpoint (
        .clk_i, .rst_n, `DITDAH_AXI_CONNECT(s_axi),
        .rd_en_o(rd_en), .rd_addr_o(rd_addr), .rd_data_i(rd_data),
        .wr_en_o(unused_wr_en), .wr_addr_o(unused_wr_addr),
        .wr_data_o(unused_wr_data), .wr_strb_o(unused_wr_strb)
    );
endmodule
