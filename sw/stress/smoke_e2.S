// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Bare-metal RV32IMAC/B smoke test for DitDah-E2:
//   - Configures NS16550A UART2 (0x1000_0000, reg-shift=2, 40 MHz / 115200 baud)
//   - Verifies rdtime/rdtimeh CSRs match incrementing CLINT mtime (0x0200_bff8)
//   - Arms CLINT mtimecmp (0x0200_4000) and verifies machine timer IRQ (mtip)
//   - Prints "E2_OK:MTIP=1,RDTIME=1\n" over UART2

    .section .text.init, "ax"
    .global _start
    .option norelax

_start:
    la      sp, _stack_top
    li      s0, 0               // s0 = mtip_seen flag

    la      t0, trap_handler
    csrw    mtvec, t0

    // Configure NS16550A UART2 at 0x1000_0000 (40 MHz / (16 * 22), 8N1)
    li      s1, 0x10000000
    li      t0, 0x00
    sw      t0, 0x04(s1)
    li      t0, 0x83
    sw      t0, 0x0c(s1)
    li      t0, 22
    sw      t0, 0x00(s1)
    li      t0, 0x00
    sw      t0, 0x04(s1)
    li      t0, 0x03
    sw      t0, 0x0c(s1)
    li      t0, 0x07
    sw      t0, 0x08(s1)

    // Verify rdtime/rdtimeh match CLINT MMIO mtime at 0x0200_bff8 / 0x0200_bffc
    li      s2, 0x02000000
    li      t1, 0xBFF8
    add     t1, s2, t1
    li      t4, 0x5A
    sw      t4, 4(t1)           // mtime_hi = 0x5A
    csrr    t5, timeh           // rdtimeh
    bne     t5, t4, trap_fail
    sw      zero, 4(t1)         // restore mtime_hi = 0
    csrr    t5, timeh
    bnez    t5, trap_fail

    // Wait for rdtime to become non-zero and increment while tracking MMIO mtime_lo
    li      t6, 4096
wait_rdtime_nz:
    csrr    t4, time
    bnez    t4, got_rdtime_nz
    addi    t6, t6, -1
    beqz    t6, trap_fail
    j       wait_rdtime_nz
got_rdtime_nz:
    li      t6, 4096
wait_rdtime_inc:
    csrr    t5, time
    bltu    t4, t5, got_rdtime_inc
    addi    t6, t6, -1
    beqz    t6, trap_fail
    j       wait_rdtime_inc
got_rdtime_inc:
    lw      t2, 0(t1)           // MMIO mtime_lo immediately after rdtime
    bltu    t2, t5, trap_fail   // mtime_lo must be >= earlier rdtime
    sub     t6, t2, t5
    li      t4, 8
    bgeu    t6, t4, trap_fail   // delta must stay tightly bounded

    // Arm CLINT timer at 0x0200_0000: mtimecmp = mtime + 5 ticks
    addi    t2, t2, 5
    li      t3, 0x4000
    add     t3, s2, t3
    li      t4, 0
    sw      t4, 4(t3)
    sw      t2, 0(t3)

    li      t0, (1 << 7)
    csrs    mie, t0
    li      t0, (1 << 3)
    csrs    mstatus, t0

wait_irq:
    beqz    s0, wait_irq

    la      a0, msg_ok
    call    uart_puts

done_loop:
    wfi
    j       done_loop

    .align 2
trap_handler:
    csrr    t0, mcause
    li      t1, 0x80000007
    bne     t0, t1, trap_fail
    li      t2, 0x02004000
    li      t3, -1
    sw      t3, 0(t2)
    sw      t3, 4(t2)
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
2:  lw      t1, 0x14(t2)
    andi    t1, t1, 0x20
    beqz    t1, 2b
    sw      t0, 0x00(t2)
    addi    a0, a0, 1
    j       1b
3:  ret

    .section .rodata
msg_ok:
    .asciz "E2_OK:MTIP=1,RDTIME=1\n"
msg_fail:
    .asciz "E2_FAIL\n"
