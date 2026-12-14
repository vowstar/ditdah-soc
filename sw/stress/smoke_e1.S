// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Bare-metal RV32EC smoke test for DitDah-E1 (uses x0..x15 only):
//   - Configures NS16550A UART1 (0x1000_0000, reg-shift=2, 40 MHz / 115200 baud)
//   - Arms CLINT mtimecmp (0x0200_4000) and verifies machine timer IRQ (mtip)
//   - Prints "E1_OK:MTIP=1\n" over UART1

    .section .text.init, "ax"
    .global _start
    .option norelax

_start:
    la      sp, _stack_top
    li      s0, 0               // s0 = mtip_seen flag

    // Install machine trap handler
    la      t0, trap_handler
    csrw    mtvec, t0

    // Configure NS16550A UART1 at 0x1000_0000 (40 MHz / (16 * 22), 8N1)
    li      s1, 0x10000000
    li      t0, 0x00
    sw      t0, 0x04(s1)        // IER = 0
    li      t0, 0x83
    sw      t0, 0x0c(s1)        // LCR = DLAB | 8N1
    li      t0, 22
    sw      t0, 0x00(s1)        // DLL = 22
    li      t0, 0x00
    sw      t0, 0x04(s1)        // DLM = 0
    li      t0, 0x03
    sw      t0, 0x0c(s1)        // LCR = 8N1
    li      t0, 0x07
    sw      t0, 0x08(s1)        // FCR = enable & reset FIFOs

    // Arm CLINT timer at 0x0200_0000: mtimecmp = mtime + 5 ticks (5 us @ 1 MHz)
    li      a1, 0x02000000
    li      a2, 0xBFF8
    add     a2, a1, a2
    lw      a3, 0(a2)           // mtime_lo
    addi    a3, a3, 5
    li      a4, 0x4000
    add     a4, a1, a4
    li      a5, 0
    sw      a5, 4(a4)           // mtimecmp_hi = 0
    sw      a3, 0(a4)           // mtimecmp_lo = mtime + 5

    // Enable MTIE (bit 7) and MIE (bit 3)
    li      t0, (1 << 7)
    csrs    mie, t0
    li      t0, (1 << 3)
    csrs    mstatus, t0

wait_irq:
    beqz    s0, wait_irq

    // Print pass banner over UART1
    la      a0, msg_ok
    call    uart_puts

done_loop:
    wfi
    j       done_loop

    .align 2
trap_handler:
    csrr    t0, mcause
    li      t1, 0x80000007      // Machine timer interrupt
    bne     t0, t1, trap_fail
    // Clear mtip by setting mtimecmp = ~0
    li      t2, 0x02004000
    li      a5, -1
    sw      a5, 0(t2)
    sw      a5, 4(t2)
    li      s0, 1
    mret

trap_fail:
    la      a0, msg_fail
    call    uart_puts
1:  j       1b

uart_puts:
    li      t2, 0x10000000
1:  lbu     t0, 0(a0)
    beqz    t0, 3f
2:  lw      t1, 0x14(t2)        // LSR
    andi    t1, t1, 0x20        // THRE
    beqz    t1, 2b
    sw      t0, 0x00(t2)        // THR
    addi    a0, a0, 1
    j       1b
3:  ret

    .section .rodata
msg_ok:
    .asciz "E1_OK:MTIP=1\n"
msg_fail:
    .asciz "E1_FAIL\n"
