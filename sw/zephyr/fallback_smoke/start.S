/* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> */
/* SPDX-License-Identifier: MIT */

#if __riscv_xlen == 64
#define REG_S sd
#define REG_L ld
#define REGBYTES 8
#else
#define REG_S sw
#define REG_L lw
#define REGBYTES 4
#endif

	.section .text.start, "ax"
	.globl _start
	.globl __start
_start:
__start:
	csrci mstatus, 8
	csrw mie, zero
	la sp, __stack_top
	la t0, _trap_entry
	csrw mtvec, t0

	/* Zero BSS */
	la t0, __bss_start
	la t1, __bss_end
1:
	bgeu t0, t1, 2f
	REG_S zero, 0(t0)
	addi t0, t0, REGBYTES
	j 1b
2:
	call smoke_main
3:
	wfi
	j 3b

	.balign 4
_trap_entry:
#ifdef __riscv_abi_rve
	addi sp, sp, -(12 * REGBYTES)
	REG_S ra,  (0 * REGBYTES)(sp)
	REG_S t0,  (1 * REGBYTES)(sp)
	REG_S t1,  (2 * REGBYTES)(sp)
	REG_S t2,  (3 * REGBYTES)(sp)
	REG_S a0,  (4 * REGBYTES)(sp)
	REG_S a1,  (5 * REGBYTES)(sp)
	REG_S a2,  (6 * REGBYTES)(sp)
	REG_S a3,  (7 * REGBYTES)(sp)
	REG_S a4,  (8 * REGBYTES)(sp)
	REG_S a5,  (9 * REGBYTES)(sp)
	csrr a0, mcause
	csrr a1, mepc
	call smoke_trap_handler
	REG_L ra,  (0 * REGBYTES)(sp)
	REG_L t0,  (1 * REGBYTES)(sp)
	REG_L t1,  (2 * REGBYTES)(sp)
	REG_L t2,  (3 * REGBYTES)(sp)
	REG_L a0,  (4 * REGBYTES)(sp)
	REG_L a1,  (5 * REGBYTES)(sp)
	REG_L a2,  (6 * REGBYTES)(sp)
	REG_L a3,  (7 * REGBYTES)(sp)
	REG_L a4,  (8 * REGBYTES)(sp)
	REG_L a5,  (9 * REGBYTES)(sp)
	addi sp, sp, (12 * REGBYTES)
#else
	addi sp, sp, -(16 * REGBYTES)
	REG_S ra,  (0 * REGBYTES)(sp)
	REG_S t0,  (1 * REGBYTES)(sp)
	REG_S t1,  (2 * REGBYTES)(sp)
	REG_S t2,  (3 * REGBYTES)(sp)
	REG_S t3,  (4 * REGBYTES)(sp)
	REG_S t4,  (5 * REGBYTES)(sp)
	REG_S t5,  (6 * REGBYTES)(sp)
	REG_S t6,  (7 * REGBYTES)(sp)
	REG_S a0,  (8 * REGBYTES)(sp)
	REG_S a1,  (9 * REGBYTES)(sp)
	REG_S a2,  (10 * REGBYTES)(sp)
	REG_S a3,  (11 * REGBYTES)(sp)
	REG_S a4,  (12 * REGBYTES)(sp)
	REG_S a5,  (13 * REGBYTES)(sp)
	REG_S a6,  (14 * REGBYTES)(sp)
	REG_S a7,  (15 * REGBYTES)(sp)
	csrr a0, mcause
	csrr a1, mepc
	call smoke_trap_handler
	REG_L ra,  (0 * REGBYTES)(sp)
	REG_L t0,  (1 * REGBYTES)(sp)
	REG_L t1,  (2 * REGBYTES)(sp)
	REG_L t2,  (3 * REGBYTES)(sp)
	REG_L t3,  (4 * REGBYTES)(sp)
	REG_L t4,  (5 * REGBYTES)(sp)
	REG_L t5,  (6 * REGBYTES)(sp)
	REG_L t6,  (7 * REGBYTES)(sp)
	REG_L a0,  (8 * REGBYTES)(sp)
	REG_L a1,  (9 * REGBYTES)(sp)
	REG_L a2,  (10 * REGBYTES)(sp)
	REG_L a3,  (11 * REGBYTES)(sp)
	REG_L a4,  (12 * REGBYTES)(sp)
	REG_L a5,  (13 * REGBYTES)(sp)
	REG_L a6,  (14 * REGBYTES)(sp)
	REG_L a7,  (15 * REGBYTES)(sp)
	addi sp, sp, (16 * REGBYTES)
#endif
	mret
