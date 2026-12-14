/* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> */
/* SPDX-License-Identifier: MIT */

#include <zephyr/kernel.h>
#include <zephyr/sys/printk.h>

int main(void)
{
	printk("Hello World! %s (%u Hz timebase)\n",
	       CONFIG_BOARD_TARGET,
	       (unsigned int)sys_clock_hw_cycles_per_sec());
	return 0;
}
