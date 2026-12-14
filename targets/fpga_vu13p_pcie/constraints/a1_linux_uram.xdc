# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Constraints for 4-hart RVA23S64 DitDah-A1 SoC with on-chip UltraRAM288
# main memory on vu13p_pcie (XCVU13P FHGB2104, Bank 71 = 1.8V).

# ----------------------------------------------------------------------------
# 100 MHz system clock and reset (SLR2 Bank 71, 1.8V)
# ----------------------------------------------------------------------------
set_property PACKAGE_PIN J28 [get_ports {sys_clk100m_p}]
set_property PACKAGE_PIN J29 [get_ports {sys_clk100m_n}]
set_property IOSTANDARD LVDS [get_ports {sys_clk100m_p}]
set_property IOSTANDARD LVDS [get_ports {sys_clk100m_n}]
set_property DIFF_TERM_ADV TERM_100 [get_ports {sys_clk100m_p}]
set_property DIFF_TERM_ADV TERM_100 [get_ports {sys_clk100m_n}]
set_property DQS_BIAS TRUE [get_ports {sys_clk100m_p}]
set_property DQS_BIAS TRUE [get_ports {sys_clk100m_n}]
create_clock -period 10.000 -name sys_clk100m [get_ports {sys_clk100m_p}]

set_property -dict {PACKAGE_PIN A30 IOSTANDARD LVCMOS18} [get_ports {sys_rst_n}]
set_false_path -from [get_ports {sys_rst_n}]

# ----------------------------------------------------------------------------
# USB-UART bridge (SLR2 Bank 71, 1.8V)
# ----------------------------------------------------------------------------
set_property -dict {PACKAGE_PIN N29 IOSTANDARD LVCMOS18} [get_ports {uart_tx}]
set_property -dict {PACKAGE_PIN N28 IOSTANDARD LVCMOS18 PULLUP TRUE} [get_ports {uart_rx}]
set_property -dict {PACKAGE_PIN M29 IOSTANDARD LVCMOS18} [get_ports {uart_rts_n}]
set_property -dict {PACKAGE_PIN M27 IOSTANDARD LVCMOS18 PULLUP TRUE} [get_ports {uart_cts_n}]
set_false_path -to [get_ports {uart_tx uart_rts_n}]
set_false_path -from [get_ports {uart_rx uart_cts_n}]

# ----------------------------------------------------------------------------
# Asynchronous CDC synchronizer inputs (2-FF *_s1_reg / *_sync_first_reg)
# ----------------------------------------------------------------------------
set_false_path -to [get_pins -hier -filter {NAME =~ "*_s1_reg*/D"}]
set_false_path -to [get_pins -hier -filter {NAME =~ "*_s1_reg*/R"}]
set_false_path -to [get_pins -hier -filter {NAME =~ "*_s2_reg*/R"}]
set_false_path -to [get_pins -hier -filter {NAME =~ "*_sync_first_reg*/D"}]

# ----------------------------------------------------------------------------
# Bitstream configuration bank voltage (Bank 0 / Bank 65 = 1.8V)
# ----------------------------------------------------------------------------
set_property CONFIG_VOLTAGE 1.8 [current_design]
set_property BITSTREAM.GENERAL.COMPRESS TRUE [current_design]
