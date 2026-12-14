// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Synchronous 64-bit AXI4 main memory backed by UltraRAM (xpm_memory_spram).
// Distributes NUM_BANKS banks evenly across NUM_SLRS clock-crossing groups
// with registered per-SLR command inputs, registered per-SLR read muxes,
// and an 8-entry response FIFO for full-rate pipelined bursts under
// arbitrary RREADY backpressure.

`include "DitDahA1AxiPorts.svh"

module DitDahA1AxiUram #(
  parameter int unsigned ADDR_WIDTH     = 32,
  parameter int unsigned DATA_WIDTH     = 64,
  parameter int unsigned ID_WIDTH       = 4,
  parameter int unsigned NUM_BANKS      = 32,
  parameter int unsigned NUM_SLRS       = 4,
  parameter int unsigned BANK_ADDR_W    = 17,
  parameter int unsigned CASCADE_HEIGHT = 4,
  parameter bit          USE_XPM_URAM   = 1'b1
) (
  input logic clk_i,
  input logic rst_n,
  `DITDAH_AXI_PORTS(s_axi, input, output)
);

  localparam int unsigned STRB_WIDTH    = DATA_WIDTH / 8;
  localparam int unsigned WORD_OFF_W    = $clog2(STRB_WIDTH);
  localparam int unsigned BANK_DEPTH    = (1 << BANK_ADDR_W);
  localparam int unsigned BANK_BITS     = BANK_DEPTH * DATA_WIDTH;
  localparam int unsigned BANKS_PER_SLR = NUM_BANKS / NUM_SLRS;
  localparam int unsigned SLR_IDX_W     = (NUM_SLRS > 1) ? $clog2(NUM_SLRS) : 1;
  localparam int unsigned LOCAL_BANK_W  = (BANKS_PER_SLR > 1) ? $clog2(BANKS_PER_SLR) : 1;
  localparam int unsigned BANK_IDX_W    = ADDR_WIDTH - (BANK_ADDR_W + WORD_OFF_W);

  localparam logic [1:0] RESP_OKAY   = 2'b00;
  localparam logic [1:0] RESP_DECERR = 2'b11;

  // Compile-time parameter checks
  initial begin
    if (DATA_WIDTH != 64)
      $error("DitDahA1AxiUram requires DATA_WIDTH == 64");
    if (NUM_SLRS == 0 || (NUM_SLRS & (NUM_SLRS - 1)) != 0)
      $error("DitDahA1AxiUram requires power-of-two NUM_SLRS");
    if (NUM_BANKS == 0 || (NUM_BANKS % NUM_SLRS) != 0)
      $error("DitDahA1AxiUram requires NUM_BANKS to be a nonzero multiple of NUM_SLRS");
  end

  typedef logic [11:0] offset_t;
  typedef struct packed {
    logic valid;
    logic [SLR_IDX_W-1:0] slr;
    logic [LOCAL_BANK_W-1:0] local_bank;
  } bank_t;

  function automatic bank_t decode_bank(input logic [ADDR_WIDTH-1:0] addr);
    logic [BANK_IDX_W-1:0] bank;
    bank = addr[ADDR_WIDTH-1:BANK_ADDR_W+WORD_OFF_W];
    decode_bank.valid = {1'b0, bank} < (BANK_IDX_W+1)'(NUM_BANKS);
    decode_bank.slr = (NUM_SLRS == 1) ? '0 : SLR_IDX_W'(bank);
    decode_bank.local_bank = LOCAL_BANK_W'(bank >> $clog2(NUM_SLRS));
  endfunction

  function automatic logic legal_burst(input offset_t offset, input logic [7:0] len,
                                        input logic [2:0] size, input logic [1:0] burst);
    logic [14:0] distance;
    distance = 15'(len) << size;
    if (size > 3) return 1'b0;
    case (burst)
      2'b00: return len < 16;
      2'b01: return distance <= (15'd4095 - 15'(offset));
      2'b10: return (len == 1 || len == 3 || len == 7 || len == 15) &&
                     (offset & ((12'd1 << size) - 1'b1)) == 0;
      default: return 1'b0;
    endcase
  endfunction

  function automatic offset_t next_offset(input offset_t offset, input logic [2:0] size,
                                          input logic [1:0] burst, input offset_t wrap_mask);
    offset_t step, incr;
    step = 12'd1 << size;
    incr = (offset & ~(step - 1'b1)) + step;
    case (burst)
      2'b01:   return incr;
      2'b10:   return (offset & ~wrap_mask) | (incr & wrap_mask);
      default: return offset;
    endcase
  endfunction

  // -------------------------------------------------------------------------
  // Independent Write and Read AXI4 Channel FSMs
  // -------------------------------------------------------------------------
  typedef enum logic [1:0] {
    W_IDLE   = 2'd0,
    W_DATA   = 2'd1,
    W_COMMIT = 2'd2,
    W_RESP   = 2'd3
  } w_state_t;

  typedef enum logic [0:0] {
    R_IDLE   = 1'b0,
    R_ACTIVE = 1'b1
  } r_state_t;

  w_state_t              w_state_q;
  logic [ID_WIDTH-1:0]   w_id_q;
  offset_t               w_offset_q;
  bank_t                 w_bank_q;
  logic [ADDR_WIDTH-1:12] w_page_q;
  logic                  w_legal_q;
  logic [7:0]            w_rem_q;
  logic [2:0]            w_size_q;
  logic [1:0]            w_burst_q;
  offset_t               w_wrap_mask_q;
  logic                  w_decerr_q;

  r_state_t              r_state_q;
  logic [ID_WIDTH-1:0]   r_id_q;
  offset_t               r_offset_q;
  bank_t                 r_bank_q;
  logic [ADDR_WIDTH-1:12] r_page_q;
  logic                  r_legal_q;
  logic [7:0]            r_rem_q;
  logic [2:0]            r_size_q;
  logic [1:0]            r_burst_q;
  offset_t               r_wrap_mask_q;

  // Read outstanding counter (pipeline stages + 8-entry response FIFO <= 8)
  logic [3:0] rd_out_cnt_q;
  logic       last_was_wr_q;

  // Response FIFO (8 entries, guarantees zero overflow under any RREADY stall)
  localparam int unsigned FIFO_W = DATA_WIDTH + 2 + ID_WIDTH + 1;
  logic [FIFO_W-1:0] r_fifo_q [0:7];
  logic [3:0]        r_fifo_wptr_q;
  logic [3:0]        r_fifo_rptr_q;

  wire r_fifo_empty = (r_fifo_wptr_q == r_fifo_rptr_q);
  wire r_pop        = !r_fifo_empty && s_axi_rready;

  // Single-port URAM command arbitration (strictly mutually exclusive;
  // s_axi_wready never depends combinationally on s_axi_wvalid)
  wire r_req_valid = (r_state_q == R_ACTIVE) && (rd_out_cnt_q < 4'd8);
  wire w_in_data   = (w_state_q == W_DATA);
  wire grant_wr    = w_in_data && (!r_req_valid || !last_was_wr_q);
  wire grant_rd    = r_req_valid && (!(w_in_data && s_axi_wvalid) || last_was_wr_q);

  assign s_axi_awready = rst_n && (w_state_q == W_IDLE);
  assign s_axi_wready  = rst_n && grant_wr;
  assign s_axi_bvalid  = (w_state_q == W_RESP);
  assign s_axi_bid     = w_id_q;
  assign s_axi_bresp   = w_decerr_q ? RESP_DECERR : RESP_OKAY;

  assign s_axi_arready = rst_n && (r_state_q == R_IDLE);
  assign s_axi_rvalid  = !r_fifo_empty;
  assign {s_axi_rdata, s_axi_rresp, s_axi_rid, s_axi_rlast} = r_fifo_q[r_fifo_rptr_q[2:0]];

  wire w_fire = s_axi_wvalid && s_axi_wready;
  wire r_fire = r_req_valid && grant_rd;

  // Legal bursts stay on the captured page. Tiny simulation banks may share one page.
  wire [ADDR_WIDTH-1:0] w_addr = {w_page_q, w_offset_q};
  wire [ADDR_WIDTH-1:0] r_addr = {r_page_q, r_offset_q};
  wire [BANK_ADDR_W-1:0] w_word = w_addr[BANK_ADDR_W+WORD_OFF_W-1:WORD_OFF_W];
  wire [BANK_ADDR_W-1:0] r_word = r_addr[BANK_ADDR_W+WORD_OFF_W-1:WORD_OFF_W];
  bank_t w_bank, r_bank;
  if (BANK_ADDR_W + WORD_OFF_W >= 12) begin : g_page_bank
    assign w_bank = w_bank_q;
    assign r_bank = r_bank_q;
  end else begin : g_subpage_bank
    assign w_bank = decode_bank(w_addr);
    assign r_bank = decode_bank(r_addr);
  end
  wire w_in_range = w_legal_q && w_bank.valid;
  wire r_in_range = r_legal_q && r_bank.valid;

  // Write channel FSM
  always_ff @(posedge clk_i) begin
    if (!rst_n) begin
      w_state_q     <= W_IDLE;
      w_id_q        <= '0;
      w_offset_q    <= '0;
      w_page_q      <= '0;
      w_bank_q      <= '0;
      w_legal_q     <= 1'b0;
      w_rem_q       <= 8'd0;
      w_size_q      <= 3'd0;
      w_burst_q     <= 2'd0;
      w_wrap_mask_q <= '0;
      w_decerr_q    <= 1'b0;
    end else begin
      case (w_state_q)
        W_IDLE: begin
          if (s_axi_awvalid && s_axi_awready) begin
            w_id_q        <= s_axi_awid;
            w_offset_q    <= s_axi_awaddr[11:0];
            w_page_q      <= s_axi_awaddr[ADDR_WIDTH-1:12];
            w_bank_q      <= decode_bank(s_axi_awaddr);
            w_legal_q     <= legal_burst(s_axi_awaddr[11:0], s_axi_awlen, s_axi_awsize, s_axi_awburst);
            w_rem_q       <= s_axi_awlen;
            w_size_q      <= s_axi_awsize;
            w_burst_q     <= s_axi_awburst;
            w_wrap_mask_q <= ((offset_t'(s_axi_awlen) + 12'd1) << s_axi_awsize) - 12'd1;
            w_decerr_q    <= 1'b0;
            w_state_q     <= W_DATA;
          end
        end
        W_DATA: begin
          if (w_fire) begin
            if (!w_in_range)
              w_decerr_q <= 1'b1;
            if (w_rem_q == 8'd0) begin
              w_state_q <= W_COMMIT;
            end else begin
              w_rem_q    <= w_rem_q - 8'd1;
              w_offset_q <= next_offset(w_offset_q, w_size_q, w_burst_q, w_wrap_mask_q);
            end
          end
        end
        W_COMMIT: begin
          w_state_q <= W_RESP;
        end
        W_RESP: begin
          if (s_axi_bready)
            w_state_q <= W_IDLE;
        end
        default: w_state_q <= W_IDLE;
      endcase
    end
  end

  // Read channel FSM + arbiter fairness + outstanding tracker
  always_ff @(posedge clk_i) begin
    if (!rst_n) begin
      r_state_q     <= R_IDLE;
      r_id_q        <= '0;
      r_offset_q    <= '0;
      r_page_q      <= '0;
      r_bank_q      <= '0;
      r_legal_q     <= 1'b0;
      r_rem_q       <= 8'd0;
      r_size_q      <= 3'd0;
      r_burst_q     <= 2'd0;
      r_wrap_mask_q <= '0;
      rd_out_cnt_q  <= 4'd0;
      last_was_wr_q <= 1'b0;
    end else begin
      case (r_state_q)
        R_IDLE: begin
          if (s_axi_arvalid && s_axi_arready) begin
            r_id_q        <= s_axi_arid;
            r_offset_q    <= s_axi_araddr[11:0];
            r_page_q      <= s_axi_araddr[ADDR_WIDTH-1:12];
            r_bank_q      <= decode_bank(s_axi_araddr);
            r_legal_q     <= legal_burst(s_axi_araddr[11:0], s_axi_arlen, s_axi_arsize, s_axi_arburst);
            r_rem_q       <= s_axi_arlen;
            r_size_q      <= s_axi_arsize;
            r_burst_q     <= s_axi_arburst;
            r_wrap_mask_q <= ((offset_t'(s_axi_arlen) + 12'd1) << s_axi_arsize) - 12'd1;
            r_state_q     <= R_ACTIVE;
          end
        end
        R_ACTIVE: begin
          if (r_fire) begin
            if (r_rem_q == 8'd0) begin
              r_state_q <= R_IDLE;
            end else begin
              r_rem_q    <= r_rem_q - 8'd1;
              r_offset_q <= next_offset(r_offset_q, r_size_q, r_burst_q, r_wrap_mask_q);
            end
          end
        end
        default: r_state_q <= R_IDLE;
      endcase

      if (r_fire && !r_pop)
        rd_out_cnt_q <= rd_out_cnt_q + 4'd1;
      else if (!r_fire && r_pop)
        rd_out_cnt_q <= rd_out_cnt_q - 4'd1;

      if (w_fire)
        last_was_wr_q <= 1'b1;
      else if (r_fire)
        last_was_wr_q <= 1'b0;
    end
  end

  // -------------------------------------------------------------------------
  // Read Metadata Pipeline (S1..S4 matching S1 input reg +
  // 2-cycle URAM read latency + S4 per-SLR output mux reg)
  // -------------------------------------------------------------------------
  logic                    rp1_vld_q,   rp2_vld_q,   rp3_vld_q,   rp4_vld_q;
  logic [SLR_IDX_W-1:0]    rp1_slr_q,   rp2_slr_q,   rp3_slr_q,   rp4_slr_q;
  logic [ID_WIDTH-1:0]     rp1_id_q,    rp2_id_q,    rp3_id_q,    rp4_id_q;
  logic                    rp1_last_q,  rp2_last_q,  rp3_last_q,  rp4_last_q;
  logic                    rp1_err_q,   rp2_err_q,   rp3_err_q,   rp4_err_q;

  always_ff @(posedge clk_i) begin
    if (!rst_n) begin
      rp1_vld_q  <= 1'b0; rp2_vld_q  <= 1'b0; rp3_vld_q  <= 1'b0; rp4_vld_q  <= 1'b0;
      rp1_slr_q  <= '0;   rp2_slr_q  <= '0;   rp3_slr_q  <= '0;   rp4_slr_q  <= '0;
      rp1_id_q   <= '0;   rp2_id_q   <= '0;   rp3_id_q   <= '0;   rp4_id_q   <= '0;
      rp1_last_q <= 1'b0; rp2_last_q <= 1'b0; rp3_last_q <= 1'b0; rp4_last_q <= 1'b0;
      rp1_err_q  <= 1'b0; rp2_err_q  <= 1'b0; rp3_err_q  <= 1'b0; rp4_err_q  <= 1'b0;
    end else begin
      rp1_vld_q  <= r_fire;
      rp1_slr_q  <= r_bank.slr;
      rp1_id_q   <= r_id_q;
      rp1_last_q <= (r_rem_q == 8'd0);
      rp1_err_q  <= !r_in_range;

      rp2_vld_q  <= rp1_vld_q;
      rp2_slr_q  <= rp1_slr_q;
      rp2_id_q   <= rp1_id_q;
      rp2_last_q <= rp1_last_q;
      rp2_err_q  <= rp1_err_q;

      rp3_vld_q  <= rp2_vld_q;
      rp3_slr_q  <= rp2_slr_q;
      rp3_id_q   <= rp2_id_q;
      rp3_last_q <= rp2_last_q;
      rp3_err_q  <= rp2_err_q;

      rp4_vld_q  <= rp3_vld_q;
      rp4_slr_q  <= rp3_slr_q;
      rp4_id_q   <= rp3_id_q;
      rp4_last_q <= rp3_last_q;
      rp4_err_q  <= rp3_err_q;
    end
  end

  // -------------------------------------------------------------------------
  // Per-SLR UltraRAM Bank Groups (registered input + 2-cycle URAM + reg mux)
  // -------------------------------------------------------------------------
  logic [DATA_WIDTH-1:0] slr_rdata_q [0:NUM_SLRS-1];

  genvar s, b;
  generate
    for (s = 0; s < NUM_SLRS; s++) begin : g_slr
      // Pipe S1: Per-SLR registered command/data slice (FF-to-FF SLL crossing)
      (* MAX_FANOUT = 64 *) logic                    req_en_q;
      (* MAX_FANOUT = 64 *) logic [STRB_WIDTH-1:0]   req_we_q;
      (* MAX_FANOUT = 64 *) logic [LOCAL_BANK_W-1:0] req_lbank_q;
      (* MAX_FANOUT = 64 *) logic [BANK_ADDR_W-1:0]  req_word_q;
      (* MAX_FANOUT = 64 *) logic [DATA_WIDTH-1:0]   req_wdata_q;

      // Local bank-select pipeline for S4 read mux inside this SLR
      logic [LOCAL_BANK_W-1:0] rbank_s2_q;
      logic [LOCAL_BANK_W-1:0] rbank_s3_q;

      wire slr_wr_hit = w_fire && w_in_range && (w_bank.slr == SLR_IDX_W'(s));
      wire slr_rd_hit = r_fire && r_in_range && (r_bank.slr == SLR_IDX_W'(s));

      always_ff @(posedge clk_i) begin
        if (!rst_n) begin
          req_en_q    <= 1'b0;
          req_we_q    <= '0;
          req_lbank_q <= '0;
          req_word_q  <= '0;
          req_wdata_q <= '0;
          rbank_s2_q  <= '0;
          rbank_s3_q  <= '0;
        end else begin
          req_en_q    <= slr_wr_hit || slr_rd_hit;
          req_we_q    <= slr_wr_hit ? s_axi_wstrb : '0;
          req_lbank_q <= slr_wr_hit ? w_bank.local_bank : r_bank.local_bank;
          req_word_q  <= slr_wr_hit ? w_word  : r_word;
          if (slr_wr_hit)
            req_wdata_q <= s_axi_wdata;
          rbank_s2_q  <= req_lbank_q;
          rbank_s3_q  <= rbank_s2_q;
        end
      end

      logic [DATA_WIDTH-1:0] bank_dout [0:BANKS_PER_SLR-1];

      for (b = 0; b < BANKS_PER_SLR; b++) begin : g_bank
        wire bank_en = req_en_q && (req_lbank_q == LOCAL_BANK_W'(b));

        if (USE_XPM_URAM) begin : g_xpm
          logic unused_sbit, unused_dbit;

          xpm_memory_spram #(
            .ADDR_WIDTH_A       (BANK_ADDR_W),
            .AUTO_SLEEP_TIME    (0),
            .BYTE_WRITE_WIDTH_A (8),
            .CASCADE_HEIGHT     (CASCADE_HEIGHT),
            .ECC_MODE           ("no_ecc"),
            .MEMORY_INIT_FILE   ("none"),
            .MEMORY_INIT_PARAM  (""),
            .MEMORY_OPTIMIZATION("true"),
            .MEMORY_PRIMITIVE   ("ultra"),
            .MEMORY_SIZE        (BANK_BITS),
            .MESSAGE_CONTROL    (0),
            .READ_DATA_WIDTH_A  (DATA_WIDTH),
            .READ_LATENCY_A     (2),
            .READ_RESET_VALUE_A ("0"),
            .RST_MODE_A         ("SYNC"),
            .SIM_ASSERT_CHK     (0),
            .USE_MEM_INIT       (0),
            .WAKEUP_TIME        ("disable_sleep"),
            .WRITE_DATA_WIDTH_A (DATA_WIDTH),
            .WRITE_MODE_A       ("no_change")
          ) u_uram (
            .sleep         (1'b0),
            .clka          (clk_i),
            .rsta          (!rst_n),
            .ena           (bank_en),
            .regcea        (1'b1),
            .wea           (req_we_q),
            .addra         (req_word_q),
            .dina          (req_wdata_q),
            .injectsbiterra(1'b0),
            .injectdbiterra(1'b0),
            .douta         (bank_dout[b]),
            .sbiterra      (unused_sbit),
            .dbiterra      (unused_dbit)
          );
        end else begin : g_sim
          // Cycle-accurate 2-cycle behavioral model for formal & RTL simulation
          logic [DATA_WIDTH-1:0] mem [0:BANK_DEPTH-1];
          logic [DATA_WIDTH-1:0] s1_dout_q;
          logic [DATA_WIDTH-1:0] s2_dout_q;

          always_ff @(posedge clk_i) begin
            if (!rst_n) begin
              s1_dout_q <= '0;
              s2_dout_q <= '0;
            end else begin
              if (bank_en) begin
                if (|req_we_q) begin
                  for (int lane = 0; lane < STRB_WIDTH; lane++) begin
                    if (req_we_q[lane])
                      mem[req_word_q][lane*8 +: 8] <= req_wdata_q[lane*8 +: 8];
                  end
                end else begin
                  s1_dout_q <= mem[req_word_q];
                end
              end
              s2_dout_q <= s1_dout_q;
            end
          end

          assign bank_dout[b] = s2_dout_q;
        end
      end

      // Pipe S4: Registered per-SLR read mux (keeps bank fan-in local to SLR)
      always_ff @(posedge clk_i) begin
        if (!rst_n) begin
          slr_rdata_q[s] <= '0;
        end else begin
          slr_rdata_q[s] <= bank_dout[rbank_s3_q];
        end
      end
    end
  endgenerate

  // -------------------------------------------------------------------------
  // Pipe S5: Top SLR Mux -> 8-Entry Read Response FIFO
  // -------------------------------------------------------------------------
  wire [DATA_WIDTH-1:0] top_rdata = rp4_err_q ? '0 : slr_rdata_q[rp4_slr_q];
  wire [1:0]            top_rresp = rp4_err_q ? RESP_DECERR : RESP_OKAY;

  always_ff @(posedge clk_i) begin
    if (!rst_n) begin
      r_fifo_wptr_q <= 4'd0;
      r_fifo_rptr_q <= 4'd0;
    end else begin
      if (rp4_vld_q) begin
        r_fifo_q[r_fifo_wptr_q[2:0]] <= {top_rdata, top_rresp, rp4_id_q, rp4_last_q};
        r_fifo_wptr_q                <= r_fifo_wptr_q + 4'd1;
      end
      if (r_pop) begin
        r_fifo_rptr_q <= r_fifo_rptr_q + 4'd1;
      end
    end
  end

  logic unused_axi_meta;
  assign unused_axi_meta = ^{
    1'b0,
    s_axi_awlock, s_axi_awcache, s_axi_awprot, s_axi_awqos, s_axi_wlast,
    s_axi_arlock, s_axi_arcache, s_axi_arprot, s_axi_arqos
  };

endmodule
