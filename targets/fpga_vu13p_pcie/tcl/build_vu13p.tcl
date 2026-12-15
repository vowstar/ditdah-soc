# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Parameterized non-project Vivado batch build for Syntheke-generated DitDah-SoC designs.
# Consumes post-memory-replacement RTL in RTL_DIR (build/<design>/rtl_usp/filelist.f).

set script_dir   [file dirname [file normalize [info script]]]
set target_dir   [file normalize [file join $script_dir ..]]
set repo_root    [file normalize [file join $target_dir .. ..]]

source [file join $repo_root tech fpga_xilinx_usp flow vivado_common.tcl]

set design       [expr {[info exists ::env(DESIGN)]         ? $::env(DESIGN)         : "vu13p_4h_rvv_stress"}]
set top_module   [expr {[info exists ::env(TOP_MODULE)]     ? $::env(TOP_MODULE)     : [expr {$design eq "hetero_a1_e1_e2" ? "vu13p_hetero_top" : "vu13p_syntheke_top"}]}]
set part         [expr {[info exists ::env(FPGA_PART)]      ? $::env(FPGA_PART)      : "xcvu13p-fhgb2104-2-e"}]
set rtl_dir      [expr {[info exists ::env(RTL_DIR)]        ? $::env(RTL_DIR)        : [file join $repo_root build $design rtl_usp]}]
set out_dir      [expr {[info exists ::env(OUT_DIR)]        ? $::env(OUT_DIR)        : [file join $repo_root build "vu13p_${design}"]}]
set cpu_clk_mhz  [expr {[info exists ::env(CPU_CLK_MHZ)]    ? $::env(CPU_CLK_MHZ)    : "40"}]
set uram_mb      [expr {[info exists ::env(URAM_MB)]        ? $::env(URAM_MB)        : "40"}]
set threads      [expr {[info exists ::env(VIVADO_THREADS)] ? $::env(VIVADO_THREADS) : 16}]
set aux_ip_dir   [expr {[info exists ::env(AUX_IP_DIR)]     ? $::env(AUX_IP_DIR)     : [file join $out_dir ip_aux]}]

if {![file exists [file join $rtl_dir filelist.f]]} {
    error "Missing Syntheke/USP filelist.f in $rtl_dir (run elaborate + replace_memories_usp.py first)"
}

file mkdir $out_dir
file mkdir $aux_ip_dir
set_param general.maxThreads $threads

create_project -in_memory -part $part
set_property target_language Verilog [current_project]
set_property XPM_LIBRARIES {XPM_MEMORY} [current_project]

# JTAG-AXI master IP
set jtag_xci [file join $aux_ip_dir jtag_axi_0 jtag_axi_0.xci]
if {[file exists $jtag_xci]} {
    read_ip $jtag_xci
} else {
    create_ip -name jtag_axi -vendor xilinx.com -library ip -module_name jtag_axi_0 -dir $aux_ip_dir
    set ip [get_ips jtag_axi_0]
    set_property -dict [list \
        CONFIG.PROTOCOL {0} CONFIG.M_AXI_DATA_WIDTH {64} CONFIG.M_AXI_ADDR_WIDTH {32} \
        CONFIG.M_AXI_ID_WIDTH {4} CONFIG.RD_TXN_QUEUE_LENGTH {1} CONFIG.WR_TXN_QUEUE_LENGTH {1}] $ip
    generate_target all $ip
    synth_ip $ip
}

# Read generated Syntheke RTL (post-BRAM/URAM replacement)
set rtl_count [ditdah_read_filelist $rtl_dir]
puts "INFO: Read $rtl_count generated RTL files from $rtl_dir"

# Read irreducible board shell and UltraScale+ primitives
set inc_dir [file join $target_dir rtl]
set shell_files [list \
    [file join $repo_root tech fpga_xilinx_usp primitives DitDahUspClkRst.sv] \
    [file join $target_dir rtl DitDahA1AxiEndpoint.sv] \
    [file join $target_dir rtl DitDahA1AxiUram.sv] \
    [file join $target_dir rtl DitDahA1JtagCtrlDemux.sv] \
]
if {$design eq "vu13p_4h_rvv_stress"} {
    lappend shell_files [file join $target_dir rtl DitDahA1BootRom.sv]
}
lappend shell_files [file join $target_dir rtl "${top_module}.sv"]
foreach f $shell_files {
    read_verilog -sv $f
}

if {$design eq "vu13p_4h_rvv_stress"} {
    set bootrom_hex [expr {[info exists ::env(BOOTROM_HEX)] ? $::env(BOOTROM_HEX) : [file join $repo_root build bootrom_4h bootrom.hex]}]
    if {![file exists $bootrom_hex]} {
        set bootrom_hex [file join $rtl_dir bootrom.hex]
    }
    if {![file exists $bootrom_hex]} {
        error "Missing bootrom.hex for vu13p_4h_rvv_stress (run 'make bootrom' or set BOOTROM_HEX)"
    }
    file copy -force $bootrom_hex [file join $out_dir bootrom.hex]
    read_mem [file join $out_dir bootrom.hex]
}

read_xdc [file join $repo_root tech fpga_xilinx_usp constraints usp_common.xdc]
read_xdc [file join $target_dir constraints a1_linux_uram.xdc]

synth_design -top $top_module -part $part -include_dirs [list $inc_dir] \
    -generic CPU_CLK_MHZ=$cpu_clk_mhz -generic URAM_MB=$uram_mb

set bram_scope [expr {$top_module eq "vu13p_hetero_top" ? "*u_hetero_soc/*" : "*u_soc/*"}]
ditdah_audit_usp_bram $bram_scope

if {$design eq "vu13p_4h_rvv_stress"} {
    set cpu_clks [get_clocks -quiet -of [get_nets -quiet cpu_clk]]
    if {[llength $cpu_clks] > 0} {
        set_clock_uncertainty -hold 0.050 -from $cpu_clks -to $cpu_clks
    }
    opt_design -directive Explore

    set is_chi [expr {[llength [get_cells -quiet u_soc/a1_cpu/fabric]] > 0}]
    set cluster_pfx [expr {$is_chi ? "u_soc/a1_cpu/fabric/cluster_0" : "u_soc/a1_cpu/cluster"}]
    for {set s 0} {$s < 4} {incr s} {
        set pb "pblock_slr${s}"
        create_pblock $pb
        resize_pblock $pb -add [list "SLR${s}"]
        set slr_uram_cells [get_cells -quiet -hier -regexp -filter {IS_PRIMITIVE == 1} "^u_uram/g_slr\\\[${s}\\\]\\..*"]
        set data_pattern [format {^u_uram/(g_slr\[%d\]\.)?slr_rdata_q_reg\[%d\](\.|\[).*} $s $s]
        set slr_rdata_regs [get_cells -quiet -hier -regexp -filter {IS_PRIMITIVE == 1 && IS_SEQUENTIAL == 1} $data_pattern]
        set core_inst [get_cells -quiet -filter {IS_PRIMITIVE == 0 && REF_NAME =~ DitDahA1Core*} "${cluster_pfx}/core_${s}_*"]
        set core_cells [concat $core_inst [get_cells -quiet [list \
            "${cluster_pfx}/data_cache_${s}" \
            "${cluster_pfx}/l2_bank_${s}" \
        ]]]
        set extra_cells {}
        if {$s == 1} {
            set slr1_list [list "${cluster_pfx}/xbar" "${cluster_pfx}/slice"]
            if {$is_chi} {
                lappend slr1_list "u_soc/a1_cpu/fabric/chi_rnf_0" "u_soc/a1_cpu/fabric/icn" "u_soc/a1_cpu/fabric/hnf"
            }
            set extra_cells [get_cells -quiet $slr1_list]
        } elseif {$s == 2} {
            set slr2_list [list "u_soc/a1_router" "u_soc/a1_uart0" "u_soc/a1_plic" "u_soc/a1_stress_gen" "u_jtag_ctrl_demux" "u_bootrom"]
            if {$is_chi} {
                lappend slr2_list "u_soc/a1_cpu/fabric/rni" "u_soc/a1_cpu/fabric/snf" "u_soc/a1_cpu/fabric/platBridge"
            } else {
                lappend slr2_list "u_soc/a1_cpu/dmaCoord" "u_soc/a1_cpu/dmaBridge" "u_soc/a1_cpu/bridge"
            }
            set extra_cells [get_cells -quiet $slr2_list]
        }
        set pb_cells [concat $core_cells $extra_cells $slr_uram_cells $slr_rdata_regs]
        if {[llength $pb_cells] > 0} {
            add_cells_to_pblock $pb $pb_cells
        }
    }

    place_design -directive Explore
    phys_opt_design -directive AggressiveExplore
    route_design -directive Explore
} else {
    opt_design
    place_design
    phys_opt_design
    route_design
}
report_timing_summary -report_unconstrained -file [file join $out_dir timing_summary.rpt]
report_cdc               -file [file join $out_dir cdc.rpt]
report_clock_interaction -delay_type min_max -file [file join $out_dir clock_interaction.rpt]
report_utilization    -file [file join $out_dir utilization.rpt]
report_utilization -slr -file [file join $out_dir utilization_slr.rpt]
report_drc            -file [file join $out_dir drc.rpt]
report_io             -file [file join $out_dir io.rpt]
write_bitstream -force [file join $out_dir "${top_module}_${design}.bit"]
exit 0
