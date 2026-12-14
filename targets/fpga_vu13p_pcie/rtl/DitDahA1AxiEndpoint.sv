// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT

`include "DitDahA1AxiPorts.svh"

module DitDahA1AxiEndpoint #(
    parameter int ADDR_WIDTH = 56,
    parameter int DATA_WIDTH = 64,
    parameter int ID_WIDTH = 4,
    parameter logic [ADDR_WIDTH-1:0] BASE_ADDR = '0,
    parameter int unsigned WINDOW_BYTES = 4096,
    parameter bit READ_ONLY = 0,
    parameter bit READ_BURSTS = 0,
    parameter logic [7:0] ACCESS_SIZES = 8'h04
) (
    input logic clk_i,
    input logic rst_n,
    `DITDAH_AXI_PORTS(s_axi, input, output),
    output logic rd_en_o,
    output logic [ADDR_WIDTH-1:0] rd_addr_o,
    input logic [DATA_WIDTH-1:0] rd_data_i,
    output logic wr_en_o,
    output logic [ADDR_WIDTH-1:0] wr_addr_o,
    output logic [DATA_WIDTH-1:0] wr_data_o,
    output logic [DATA_WIDTH/8-1:0] wr_strb_o
);
    localparam logic [1:0] OKAY = 2'b00, SLVERR = 2'b10;

    logic read_active, read_error;
    logic [7:0] read_remaining;
    logic [ADDR_WIDTH-1:0] read_step, read_wrap_mask;
    logic [1:0] read_burst;
    logic write_active, write_error;
    logic [7:0] write_remaining;

    logic unused_axi_attributes;
    assign unused_axi_attributes = ^{s_axi_awcache, s_axi_awprot, s_axi_awqos,
                                     s_axi_arcache, s_axi_arprot, s_axi_arqos};

    function automatic logic in_window(input logic [ADDR_WIDTH-1:0] addr);
        return addr >= BASE_ADDR && addr < BASE_ADDR + ADDR_WIDTH'(WINDOW_BYTES);
    endfunction

    function automatic logic legal_access(
        input logic [ADDR_WIDTH-1:0] addr,
        input logic [2:0] size,
        input logic [1:0] burst,
        input logic lock
    );
        logic [ADDR_WIDTH-1:0] mask;
        mask = (ADDR_WIDTH'(1) << size) - 1'b1;
        return in_window(addr) && (addr & mask) == '0 &&
               ACCESS_SIZES[size] && burst != 2'b11 && !lock;
    endfunction

    assign s_axi_arready = rst_n && !read_active;
    assign rd_en_o = read_active && !s_axi_rvalid &&
                     !read_error && in_window(rd_addr_o);
    assign s_axi_rdata = s_axi_rresp == OKAY ? rd_data_i : '0;

    assign s_axi_awready = rst_n && !write_active && !s_axi_bvalid;
    assign s_axi_wready = rst_n && write_active;
    assign wr_en_o = s_axi_wready && s_axi_wvalid && !write_error && s_axi_wlast;
    assign wr_data_o = s_axi_wdata;
    assign wr_strb_o = s_axi_wstrb;

    always_ff @(posedge clk_i) begin
        if (!rst_n) begin
            read_active <= 0;
            read_error <= 0;
            read_remaining <= '0;
            read_step <= '0;
            read_wrap_mask <= '0;
            read_burst <= '0;
            rd_addr_o <= '0;
            s_axi_rvalid <= 0;
            s_axi_rresp <= OKAY;
            s_axi_rid <= '0;
            s_axi_rlast <= 0;
        end else begin
            if (s_axi_arvalid && s_axi_arready) begin
                read_active <= 1;
                read_remaining <= s_axi_arlen;
                rd_addr_o <= s_axi_araddr;
                read_burst <= s_axi_arburst;
                read_step <= ADDR_WIDTH'(1) << s_axi_arsize;
                read_wrap_mask <= ((ADDR_WIDTH'(s_axi_arlen) + 1'b1) << s_axi_arsize) - 1'b1;
                s_axi_rid <= s_axi_arid;
                read_error <= !legal_access(s_axi_araddr, s_axi_arsize, s_axi_arburst,
                                            s_axi_arlock) ||
                              (!READ_BURSTS && s_axi_arlen != 0) ||
                              (s_axi_arburst == 2'b10 &&
                               !(s_axi_arlen inside {8'd1, 8'd3, 8'd7, 8'd15}));
            end
            if (read_active && !s_axi_rvalid) begin
                s_axi_rvalid <= 1;
                s_axi_rresp <= rd_en_o ? OKAY : SLVERR;
                s_axi_rlast <= read_remaining == 0;
            end
            if (s_axi_rvalid && s_axi_rready) begin
                s_axi_rvalid <= 0;
                if (s_axi_rlast) begin
                    read_active <= 0;
                end else begin
                    read_remaining <= read_remaining - 1'b1;
                    case (read_burst)
                        2'b01: rd_addr_o <= rd_addr_o + read_step;
                        2'b10: rd_addr_o <= (rd_addr_o & ~read_wrap_mask) |
                                             ((rd_addr_o + read_step) & read_wrap_mask);
                        default: ;
                    endcase
                end
            end
        end
    end

    always_ff @(posedge clk_i) begin
        if (!rst_n) begin
            write_active <= 0;
            write_error <= 0;
            write_remaining <= '0;
            wr_addr_o <= '0;
            s_axi_bvalid <= 0;
            s_axi_bid <= '0;
            s_axi_bresp <= OKAY;
        end else begin
            if (s_axi_awvalid && s_axi_awready) begin
                write_active <= 1;
                wr_addr_o <= s_axi_awaddr;
                s_axi_bid <= s_axi_awid;
                write_remaining <= s_axi_awlen;
                write_error <= READ_ONLY || s_axi_awlen != 0 ||
                               !legal_access(s_axi_awaddr, s_axi_awsize, s_axi_awburst,
                                             s_axi_awlock) || s_axi_awburst == 2'b10;
            end
            if (s_axi_wvalid && s_axi_wready) begin
                if (write_remaining == 0) begin
                    write_active <= 0;
                    s_axi_bvalid <= 1;
                    s_axi_bresp <= write_error || !s_axi_wlast ? SLVERR : OKAY;
                end else begin
                    write_remaining <= write_remaining - 1'b1;
                end
            end
            if (s_axi_bvalid && s_axi_bready) s_axi_bvalid <= 0;
        end
    end
endmodule
