/* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> */
/* SPDX-License-Identifier: MIT */

OUTPUT_ARCH(riscv)
ENTRY(_start)

MEMORY
{
	SRAM (rwx) : ORIGIN = 0x00000000, LENGTH = 128K
}

SECTIONS
{
	. = ORIGIN(SRAM);

	.text : ALIGN(4)
	{
		KEEP(*(.text.start))
		*(.text .text.*)
	} > SRAM

	.rodata : ALIGN(4)
	{
		*(.rodata .rodata.*)
	} > SRAM

	.data : ALIGN(4)
	{
		__data_start = .;
		*(.sdata .sdata.*)
		*(.data .data.*)
		__data_end = .;
	} > SRAM

	.bss (NOLOAD) : ALIGN(4)
	{
		__bss_start = .;
		*(.sbss .sbss.*)
		*(.bss .bss.*)
		*(COMMON)
		__bss_end = .;
	} > SRAM

	. = ORIGIN(SRAM) + LENGTH(SRAM);
	__stack_top = .;
}
