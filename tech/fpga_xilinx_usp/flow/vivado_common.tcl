# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Shared UltraScale+ Vivado non-project batch helpers (filelist ingestion + BRAM collision audit).

proc ditdah_read_filelist {rtl_dir} {
    set fl [open [file join $rtl_dir filelist.f] r]
    set files [split [read $fl] "\n"]
    close $fl
    set count 0
    foreach f $files {
        set f [string trim $f]
        if {$f eq ""} continue
        if {[string match "layers-*" $f] || [string match "*_DV.sv" $f] || [string match "ref_*" $f]} continue
        read_verilog -sv [file join $rtl_dir $f]
        incr count
    }
    return $count
}

proc ditdah_audit_usp_bram {hier_glob} {
    set coll_warns [get_msg_config -count -id {Synth 8-6430}]
    puts "INFO: Post-synthesis Synth 8-6430 memory-collision warnings = $coll_warns"
    if {$coll_warns > 0} {
        error "Detected $coll_warns Synth 8-6430 BRAM collision warnings"
    }
    set brams [get_cells -quiet -hier -filter "PRIMITIVE_SUBGROUP == BRAM && NAME =~ $hier_glob"]
    set bad 0
    foreach c $brams {
        set ma [get_property -quiet WRITE_MODE_A $c]
        set mb [get_property -quiet WRITE_MODE_B $c]
        if {($ma ne "" && $ma ne "READ_FIRST") || ($mb ne "" && $mb ne "READ_FIRST")} {
            puts "ERROR: Non-READ_FIRST BRAM $c (A=$ma B=$mb)"
            incr bad
        }
    }
    if {$bad > 0} {
        error "Found $bad BRAM cells without READ_FIRST mode"
    }
}
