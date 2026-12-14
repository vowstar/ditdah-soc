# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Anlogic Tang Dynasty (TD) batch synthesis and implementation template.

set part    [expr {[info exists ::env(ANLOGIC_PART)] ? $::env(ANLOGIC_PART) : "EF2L45LG144B"}]
set top     [expr {[info exists ::env(SOC_TOP)]      ? $::env(SOC_TOP)      : "DitDahSocSingleE1"}]
set out_dir [expr {[info exists ::env(OUT_DIR)]      ? $::env(OUT_DIR)      : "build/anlogic"}]

file mkdir $out_dir
import_device $part -package LQFP144
elaborate -top $top
optimize_rtl
optimize_gate -maparea [file join $out_dir ${top}_gate.area]
place
route
report_area -file [file join $out_dir area.rpt]
report_timing -file [file join $out_dir timing.rpt]
bitgen [file join $out_dir ${top}.bit]
