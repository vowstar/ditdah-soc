# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Post-opt_design 4-SLR floorplan for 16-core hierarchical cluster DitDah-A1
# on XCVU13P: 1 cluster + ring router + home node + 1/4 URAM banks per SLR,
# with Laguna USER_SLL_REG placement on inter-SLR coherent link skid FFs.

# ----------------------------------------------------------------------------
# 1. SLR0..SLR3 pblocks (cluster_s + router_s + hn_s + u_axi_uram SLR slice)
# ----------------------------------------------------------------------------
create_pblock pblock_slr0
resize_pblock pblock_slr0 -add {SLR0}
add_cells_to_pblock pblock_slr0 [get_cells -quiet -hier -filter {IS_PRIMITIVE == 0 && ((NAME =~ "u_ditdah_a1/ring/cluster_0*" && NAME !~ "u_ditdah_a1/ring/cluster_0*/*") || (NAME =~ "u_ditdah_a1/ring/router_0*" && NAME !~ "u_ditdah_a1/ring/router_0*/*") || (NAME =~ "u_ditdah_a1/ring/hn_0*" && NAME !~ "u_ditdah_a1/ring/hn_0*/*"))}]
add_cells_to_pblock pblock_slr0 [get_cells -quiet -hier -regexp -filter {IS_PRIMITIVE == 1} {^u_axi_uram/(g_slr\[0\]\.|slr_rdata_q_reg\[0\]).*$}]

create_pblock pblock_slr1
resize_pblock pblock_slr1 -add {SLR1}
add_cells_to_pblock pblock_slr1 [get_cells -quiet -hier -filter {IS_PRIMITIVE == 0 && ((NAME =~ "u_ditdah_a1/ring/cluster_1*" && NAME !~ "u_ditdah_a1/ring/cluster_1*/*") || (NAME =~ "u_ditdah_a1/ring/router_1*" && NAME !~ "u_ditdah_a1/ring/router_1*/*") || (NAME =~ "u_ditdah_a1/ring/hn_1*" && NAME !~ "u_ditdah_a1/ring/hn_1*/*"))}]
add_cells_to_pblock pblock_slr1 [get_cells -quiet -hier -regexp -filter {IS_PRIMITIVE == 1} {^u_axi_uram/(g_slr\[1\]\.|slr_rdata_q_reg\[1\]).*$}]

create_pblock pblock_slr2
resize_pblock pblock_slr2 -add {SLR2}
add_cells_to_pblock pblock_slr2 [get_cells -quiet -hier -filter {IS_PRIMITIVE == 0 && ((NAME =~ "u_ditdah_a1/ring/cluster_2*" && NAME !~ "u_ditdah_a1/ring/cluster_2*/*") || (NAME =~ "u_ditdah_a1/ring/router_2*" && NAME !~ "u_ditdah_a1/ring/router_2*/*") || (NAME =~ "u_ditdah_a1/ring/hn_2*" && NAME !~ "u_ditdah_a1/ring/hn_2*/*"))}]
add_cells_to_pblock pblock_slr2 [get_cells -quiet {u_ditdah_a1/bridge u_xbar u_excl_mon u_jtag_ctrl_demux}]
add_cells_to_pblock pblock_slr2 [get_cells -quiet -hier -regexp -filter {IS_PRIMITIVE == 1} {^u_axi_uram/(g_slr\[2\]\.|slr_rdata_q_reg\[2\]).*$}]

create_pblock pblock_slr3
resize_pblock pblock_slr3 -add {SLR3}
add_cells_to_pblock pblock_slr3 [get_cells -quiet -hier -filter {IS_PRIMITIVE == 0 && ((NAME =~ "u_ditdah_a1/ring/cluster_3*" && NAME !~ "u_ditdah_a1/ring/cluster_3*/*") || (NAME =~ "u_ditdah_a1/ring/router_3*" && NAME !~ "u_ditdah_a1/ring/router_3*/*") || (NAME =~ "u_ditdah_a1/ring/hn_3*" && NAME !~ "u_ditdah_a1/ring/hn_3*/*"))}]
add_cells_to_pblock pblock_slr3 [get_cells -quiet -hier -regexp -filter {IS_PRIMITIVE == 1} {^u_axi_uram/(g_slr\[3\]\.|slr_rdata_q_reg\[3\]).*$}]

# ----------------------------------------------------------------------------
# 2. Laguna SLL register hints on inter-SLR router xOut/yOut and link slices
#    (intra-SLR cluster_*/slice stays in local fabric with zero SLL crossings)
# ----------------------------------------------------------------------------
set_property USER_SLL_REG TRUE [get_cells -quiet -hier -filter {IS_SEQUENTIAL == 1 && REF_NAME =~ "FD*" && ((NAME =~ "u_ditdah_a1/*router_*/main*") || (NAME =~ "u_ditdah_a1/*slice*/main*" && NAME !~ "u_ditdah_a1/*cluster_*/slice/*"))}]
