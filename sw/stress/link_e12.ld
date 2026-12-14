/* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> */
/* SPDX-License-Identifier: MIT */

OUTPUT_ARCH(riscv)
ENTRY(_start)

SECTIONS {
    . = 0x00000000;
    .text : {
        *(.text.init)
        *(.text .text.*)
    }
    .rodata : ALIGN(4) {
        *(.rodata .rodata.*)
    }
    .data : ALIGN(4) {
        *(.data .data.*)
    }
    .bss : ALIGN(4) {
        *(.bss .bss.* COMMON)
    }
    _stack_top = 0x0001FF00;
}
