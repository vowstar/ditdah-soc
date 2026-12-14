# SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
# SPDX-License-Identifier: MIT
#
# Generic UltraScale+ clock and reset synchronizer timing constraints.

set_property ASYNC_REG TRUE [get_cells -quiet -hier -filter {NAME =~ *lock_s1* || NAME =~ *lock_s2*}]
set_property ASYNC_REG TRUE [get_cells -quiet -hier -filter {NAME =~ *rxd_sync_* || NAME =~ *modem_sync_*}]
