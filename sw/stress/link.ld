/* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> */
/* SPDX-License-Identifier: MIT */

OUTPUT_ARCH("riscv")
ENTRY(_start)

SECTIONS
{
  . = 0x80000000;
  .text : {
    *(.text.init)
    *(.text*)
  }
  .rodata : ALIGN(8) {
    *(.rodata*)
  }
  .data : ALIGN(8) {
    *(.data*)
  }
  .bss : ALIGN(8) {
    *(.bss*)
  }
}
