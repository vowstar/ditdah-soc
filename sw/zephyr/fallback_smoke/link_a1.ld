/* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> */
/* SPDX-License-Identifier: MIT */

OUTPUT_ARCH(riscv)
ENTRY(_start)

MEMORY
{
	RAM (rwx) : ORIGIN = 0x80000000, LENGTH = 2M
}

SECTIONS
{
	. = ORIGIN(RAM);

	.text : ALIGN(4)
	{
		KEEP(*(.text.start))
		*(.text .text.*)
	} > RAM

	.rodata : ALIGN(8)
	{
		*(.rodata .rodata.*)
	} > RAM

	.data : ALIGN(8)
	{
		__data_start = .;
		*(.sdata .sdata.*)
		*(.data .data.*)
		__data_end = .;
	} > RAM

	.bss (NOLOAD) : ALIGN(8)
	{
		__bss_start = .;
		*(.sbss .sbss.*)
		*(.bss .bss.*)
		*(COMMON)
		__bss_end = .;
	} > RAM

	. = ALIGN(16);
	. += 0x4000;
	__stack_top = .;
}
