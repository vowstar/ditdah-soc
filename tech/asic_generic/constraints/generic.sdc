# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Generic ASIC SDC template for DitDah-SoC synthesis and implementation.

set clk_period_ns [expr {[info exists ::env(CLK_PERIOD_NS)] ? $::env(CLK_PERIOD_NS) : 10.0}]

create_clock -name sys_clk -period $clk_period_ns [get_ports {clk_i}]
set_clock_uncertainty -setup [expr {$clk_period_ns * 0.05}] [get_clocks {sys_clk}]
set_clock_uncertainty -hold  0.050 [get_clocks {sys_clk}]

set_false_path -from [get_ports {rst_n}]
set_input_delay  -clock sys_clk [expr {$clk_period_ns * 0.25}] [remove_from_collection [all_inputs] [get_ports {clk_i rst_n}]]
set_output_delay -clock sys_clk [expr {$clk_period_ns * 0.25}] [all_outputs]
