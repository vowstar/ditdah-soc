# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Generic ASIC SDC template for DitDahMpWTopTemplate synthesis and implementation.

set clk_period_ns  [expr {[info exists ::env(CLK_PERIOD_NS)]  ? $::env(CLK_PERIOD_NS)  : 10.0}]
set rtc_period_ns  [expr {[info exists ::env(RTC_PERIOD_NS)]  ? $::env(RTC_PERIOD_NS)  : 30517.578}]
set jtag_period_ns [expr {[info exists ::env(JTAG_PERIOD_NS)] ? $::env(JTAG_PERIOD_NS) : 100.0}]

create_clock -name sys_clk  -period $clk_period_ns  [get_ports {pad_clk_i}]
create_clock -name rtc_clk  -period $rtc_period_ns  [get_ports {pad_rtc_clk_i}]
create_clock -name jtag_tck -period $jtag_period_ns [get_ports {pad_jtag_tck_i}]

set_clock_groups -asynchronous -group {sys_clk} -group {rtc_clk} -group {jtag_tck}

set_clock_uncertainty -setup [expr {$clk_period_ns * 0.05}] [get_clocks {sys_clk}]
set_clock_uncertainty -hold  0.050 [get_clocks {sys_clk}]
set_clock_uncertainty -setup 1.000 [get_clocks {rtc_clk}]
set_clock_uncertainty -hold  0.100 [get_clocks {rtc_clk}]
set_clock_uncertainty -setup 1.000 [get_clocks {jtag_tck}]
set_clock_uncertainty -hold  0.100 [get_clocks {jtag_tck}]

set_case_analysis 0 [get_ports {pad_test_mode_i pad_scan_en_i pad_cg_bypass_i}]

set_false_path -from [get_ports {pad_por_rst_n_i pad_sys_rst_n_i pad_jtag_trst_n_i}]
set_false_path -from [get_ports {pad_boot_sel_i pad_rtc_sel_i pad_resethaltreq_i pad_nmi_i}]

set sys_inputs [remove_from_collection [all_inputs] [get_ports {
    pad_clk_i pad_rtc_clk_i pad_jtag_tck_i
    pad_por_rst_n_i pad_sys_rst_n_i pad_jtag_trst_n_i
    pad_test_mode_i pad_scan_en_i pad_cg_bypass_i
    pad_boot_sel_i pad_rtc_sel_i pad_resethaltreq_i pad_nmi_i
    pad_jtag_tms_i pad_jtag_tdi_i
}]]
set sys_outputs [remove_from_collection [all_outputs] [get_ports {pad_jtag_tdo_o pad_jtag_tdo_en_o}]]

set_input_delay  -clock sys_clk  [expr {$clk_period_ns * 0.25}] $sys_inputs
set_output_delay -clock sys_clk  [expr {$clk_period_ns * 0.25}] $sys_outputs
set_input_delay  -clock jtag_tck [expr {$jtag_period_ns * 0.25}] [get_ports {pad_jtag_tms_i pad_jtag_tdi_i}]
set_output_delay -clock jtag_tck [expr {$jtag_period_ns * 0.25}] [get_ports {pad_jtag_tdo_o pad_jtag_tdo_en_o}]
