// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// 1-to-2 AXI4 demux for the JTAG-AXI master:
//   addr[31] == 1'b0 -> control/status word at 0x0000_0000, otherwise DECERR
//   addr[31] == 1'b1 -> forwarded to DitDahA1FpgaAxiXbar JTAG port (DDR4 preload)

`include "DitDahA1AxiPorts.svh"

module DitDahA1JtagCtrlDemux #(
  parameter int ADDR_WIDTH = 32,
  parameter int DATA_WIDTH = 64,
  parameter int ID_WIDTH   = 4
) (
  input  logic clk_i,
  input  logic rst_n,

  input  logic ddr4_calib_done_i,
  input  logic cpu_rst_n_i,
  input  logic status_trap_i,
  input  logic status_busy_i,
  input  logic status_sleep_i,
  output logic cpu_rst_release_o,

  `DITDAH_AXI_PORTS(s_axi, input, output),
  `DITDAH_AXI_PORTS(m_axi, output, input)
);

  typedef enum logic [2:0] {
    W_IDLE,
    W_FWD_AW,
    W_FWD_W,
    W_FWD_B,
    W_CTRL_W,
    W_CTRL_DRAIN,
    W_CTRL_WAIT_ACK,
    W_CTRL_B
  } w_state_t;

  typedef enum logic [2:0] {
    R_IDLE,
    R_FWD_AR,
    R_FWD_R,
    R_CTRL_R
  } r_state_t;

  w_state_t w_state;
  r_state_t r_state;

  logic [ADDR_WIDTH-1:0] aw_addr_q;
  logic [ID_WIDTH-1:0]   aw_id_q;
  logic [7:0]            aw_len_q;
  logic [2:0]            aw_size_q;
  logic [1:0]            aw_burst_q;
  logic                  aw_lock_q;
  logic [3:0]            aw_cache_q;
  logic [2:0]            aw_prot_q;
  logic [3:0]            aw_qos_q;
  logic                  ctrl_write_ok_q;
  logic                  rst_req_pending_q, rst_req_target_q;

  logic [ADDR_WIDTH-1:0] ar_addr_q;
  logic [ID_WIDTH-1:0]   ar_id_q;
  logic [7:0]            ar_len_q;
  logic [2:0]            ar_size_q;
  logic [1:0]            ar_burst_q;
  logic                  ar_lock_q;
  logic [3:0]            ar_cache_q;
  logic [2:0]            ar_prot_q;
  logic [3:0]            ar_qos_q;
  logic [7:0]            r_rem_q;
  logic [DATA_WIDTH-1:0] ctrl_rdata_q;

  logic [31:0] heartbeat_cnt;

  always_ff @(posedge clk_i) begin
    if (!rst_n) begin
      heartbeat_cnt <= 32'd0;
    end else begin
      heartbeat_cnt <= heartbeat_cnt + 32'd1;
    end
  end

  wire [63:0] ctrl_status_word = {
    heartbeat_cnt,
    16'hA123,
    10'd0,
    status_sleep_i,
    status_busy_i,
    status_trap_i,
    cpu_rst_n_i,
    ddr4_calib_done_i,
    cpu_rst_release_o
  };

  wire ctrl_ar_hit = (ar_addr_q[31:3] == 29'd0) && (ar_len_q == 0);
  wire rst_req_change = ctrl_write_ok_q && s_axi_wstrb[0] &&
                        (s_axi_wdata[0] != cpu_rst_release_o);
  wire mode_switching = rst_req_pending_q;

  // Write channel FSM
  always_ff @(posedge clk_i) begin
    if (!rst_n) begin
      w_state           <= W_IDLE;
      cpu_rst_release_o <= 1'b0;
      rst_req_pending_q <= 1'b0;
      rst_req_target_q  <= 1'b0;
      aw_addr_q         <= '0;
      aw_id_q           <= '0;
      aw_len_q          <= 8'd0;
      aw_size_q         <= 3'd0;
      aw_burst_q        <= 2'd0;
      aw_lock_q         <= 1'b0;
      aw_cache_q        <= 4'd0;
      aw_prot_q         <= 3'd0;
      aw_qos_q          <= 4'd0;
      ctrl_write_ok_q    <= 1'b0;
    end else begin
      case (w_state)
        W_IDLE: begin
          if (s_axi_awvalid) begin
            aw_addr_q      <= s_axi_awaddr;
            aw_id_q        <= s_axi_awid;
            aw_len_q       <= s_axi_awlen;
            aw_size_q      <= s_axi_awsize;
            aw_burst_q     <= s_axi_awburst;
            aw_lock_q      <= s_axi_awlock;
            aw_cache_q     <= s_axi_awcache;
            aw_prot_q      <= s_axi_awprot;
            aw_qos_q       <= s_axi_awqos;
            ctrl_write_ok_q <= (s_axi_awaddr[31:3] == 0) && (s_axi_awlen == 0);
            if (s_axi_awaddr[31]) begin
              w_state <= W_FWD_AW;
            end else begin
              w_state <= W_CTRL_W;
            end
          end
        end
        W_FWD_AW: begin
          if (m_axi_awready) begin
            w_state <= W_FWD_W;
          end
        end
        W_FWD_W: begin
          if (s_axi_wvalid && m_axi_wready && s_axi_wlast) begin
            w_state <= W_FWD_B;
          end
        end
        W_FWD_B: begin
          if (m_axi_bvalid && s_axi_bready) begin
            w_state <= W_IDLE;
          end
        end
        W_CTRL_W: begin
          if (s_axi_wvalid) begin
            if (!s_axi_wlast) begin
              ctrl_write_ok_q <= 1'b0;
            end else if (rst_req_change) begin
              rst_req_pending_q <= 1'b1;
              rst_req_target_q  <= s_axi_wdata[0];
              w_state <= W_CTRL_DRAIN;
            end else begin
              w_state <= W_CTRL_B;
            end
          end
        end
        W_CTRL_DRAIN: begin
          // Keep the old route through RLAST, including AR accepted with the CTRL write.
          if (r_state == R_IDLE) begin
            cpu_rst_release_o <= rst_req_target_q;
            w_state <= W_CTRL_WAIT_ACK;
          end
        end
        W_CTRL_WAIT_ACK: begin
          if (cpu_rst_n_i == cpu_rst_release_o) begin
            rst_req_pending_q <= 1'b0;
            w_state <= W_CTRL_B;
          end
        end
        W_CTRL_B: begin
          if (s_axi_bready) begin
            w_state <= W_IDLE;
          end
        end
        default: w_state <= W_IDLE;
      endcase
    end
  end

  assign s_axi_awready = rst_n && (w_state == W_IDLE);
  assign m_axi_awvalid = (w_state == W_FWD_AW);
  assign m_axi_awaddr  = aw_addr_q;
  assign m_axi_awid    = aw_id_q;
  assign m_axi_awlen   = aw_len_q;
  assign m_axi_awsize  = aw_size_q;
  assign m_axi_awburst = aw_burst_q;
  assign m_axi_awlock  = aw_lock_q;
  assign m_axi_awcache = aw_cache_q;
  assign m_axi_awprot  = aw_prot_q;
  assign m_axi_awqos   = aw_qos_q;

  assign m_axi_wvalid  = (w_state == W_FWD_W) && s_axi_wvalid;
  assign m_axi_wdata   = s_axi_wdata;
  assign m_axi_wstrb   = s_axi_wstrb;
  assign m_axi_wlast   = s_axi_wlast;
  assign s_axi_wready  = (w_state == W_FWD_W) ? m_axi_wready : (w_state == W_CTRL_W);

  assign m_axi_bready  = (w_state == W_FWD_B) && s_axi_bready;
  assign s_axi_bvalid  = (w_state == W_FWD_B) ? m_axi_bvalid : (w_state == W_CTRL_B);
  assign s_axi_bid     = (w_state == W_FWD_B) ? m_axi_bid    : aw_id_q;
  assign s_axi_bresp   = (w_state == W_FWD_B) ? m_axi_bresp  : (ctrl_write_ok_q ? 2'b00 : 2'b11);

  // Read channel FSM
  always_ff @(posedge clk_i) begin
    if (!rst_n) begin
      r_state      <= R_IDLE;
      ar_addr_q    <= '0;
      ar_id_q      <= '0;
      ar_len_q     <= 8'd0;
      ar_size_q    <= 3'd0;
      ar_burst_q   <= 2'd0;
      ar_lock_q    <= 1'b0;
      ar_cache_q   <= 4'd0;
      ar_prot_q    <= 3'd0;
      ar_qos_q     <= 4'd0;
      r_rem_q      <= 8'd0;
      ctrl_rdata_q <= '0;
    end else begin
      case (r_state)
        R_IDLE: begin
          if (s_axi_arvalid && s_axi_arready) begin
            ar_addr_q    <= s_axi_araddr;
            ar_id_q      <= s_axi_arid;
            ar_len_q     <= s_axi_arlen;
            ar_size_q    <= s_axi_arsize;
            ar_burst_q   <= s_axi_arburst;
            ar_lock_q    <= s_axi_arlock;
            ar_cache_q   <= s_axi_arcache;
            ar_prot_q    <= s_axi_arprot;
            ar_qos_q     <= s_axi_arqos;
            r_rem_q      <= s_axi_arlen;
            ctrl_rdata_q <= ctrl_status_word;
            if (s_axi_araddr[31]) begin
              r_state <= R_FWD_AR;
            end else begin
              r_state <= R_CTRL_R;
            end
          end
        end
        R_FWD_AR: begin
          if (m_axi_arready) begin
            r_state <= R_FWD_R;
          end
        end
        R_FWD_R: begin
          if (m_axi_rvalid && s_axi_rready && m_axi_rlast) begin
            r_state <= R_IDLE;
          end
        end
        R_CTRL_R: begin
          if (s_axi_rready) begin
            if (r_rem_q == 8'd0) begin
              r_state <= R_IDLE;
            end else begin
              r_rem_q <= r_rem_q - 8'd1;
            end
          end
        end
        default: r_state <= R_IDLE;
      endcase
    end
  end

  assign s_axi_arready = rst_n && (r_state == R_IDLE) && !mode_switching;
  assign m_axi_arvalid = (r_state == R_FWD_AR);
  assign m_axi_araddr  = ar_addr_q;
  assign m_axi_arid    = ar_id_q;
  assign m_axi_arlen   = ar_len_q;
  assign m_axi_arsize  = ar_size_q;
  assign m_axi_arburst = ar_burst_q;
  assign m_axi_arlock  = ar_lock_q;
  assign m_axi_arcache = ar_cache_q;
  assign m_axi_arprot  = ar_prot_q;
  assign m_axi_arqos   = ar_qos_q;

  assign m_axi_rready  = (r_state == R_FWD_R) && s_axi_rready;
  assign s_axi_rvalid  = (r_state == R_FWD_R) ? m_axi_rvalid : (r_state == R_CTRL_R);
  assign s_axi_rid     = (r_state == R_FWD_R) ? m_axi_rid    : ar_id_q;
  assign s_axi_rdata   = (r_state == R_FWD_R) ? m_axi_rdata  : (ctrl_ar_hit ? ctrl_rdata_q : '0);
  assign s_axi_rresp   = (r_state == R_FWD_R) ? m_axi_rresp  : (ctrl_ar_hit ? 2'b00 : 2'b11);
  assign s_axi_rlast   = (r_state == R_FWD_R) ? m_axi_rlast  : (r_rem_q == 8'd0);

endmodule
