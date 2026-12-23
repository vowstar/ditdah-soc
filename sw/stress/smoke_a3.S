// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Bare-metal RV64GC + RVV 1.0 smoke test for DitDah-A3:
//   - Enables mstatus.VS/FS and verifies RVV 1.0 vsetivli + vmv.v.i + vadd.vv
//   - Configures NS16550A UART (0x1000_0000, reg-shift=2, 40 MHz / 115200 baud)
//   - Verifies CLINT mtime/mtimecmp timer IRQ (mtip @ 0x0200_0000)
//   - Verifies DitDahA1StressGen (0x1001_0000) + PLIC (0x0c00_0000) MEIP src 2
//   - Verifies DitDahUartBridge (0x1002_0000) ID register
//   - Prints "A3_OK:RVV=1,MTIP=1,PLIC=1,BRIDGE=1\n" over UART

    .section .text.init, "ax"
    .global _start
    .option norelax

_start:
    la      sp, _stack_top
    li      s0, 0               // s0 = mtip_seen
    li      s1, 0               // s1 = plic_seen
    li      s2, 0               // s2 = bridge_ok
    li      s4, 0               // s4 = rvv_ok

    la      t0, trap_handler
    csrw    mtvec, t0

    // Configure NS16550A UART (0x1000_0000, 40 MHz / (16 * 22), 8N1)
    li      s3, 0x10000000
    li      t0, 0x00
    sw      t0, 0x04(s3)
    li      t0, 0x83
    sw      t0, 0x0c(s3)
    li      t0, 22
    sw      t0, 0x00(s3)
    li      t0, 0x00
    sw      t0, 0x04(s3)
    li      t0, 0x03
    sw      t0, 0x0c(s3)
    li      t0, 0x07
    sw      t0, 0x08(s3)

    // 0. Enable RVV 1.0 (mstatus.VS = Dirty, FS = Dirty) and verify vector ALU
    li      t0, (3 << 9) | (3 << 13)
    csrs    mstatus, t0
    vsetivli t0, 4, e32, m1, ta, ma
    li      t1, 4
    bne     t0, t1, skip_rvv
    vmv.v.i v1, 7
    vmv.v.i v2, 15
    vadd.vv v3, v1, v2
    vmv.x.s t0, v3
    li      t1, 22
    bne     t0, t1, skip_rvv
    li      s4, 1
skip_rvv:

    // 1. Check DitDahUartBridge ID @ 0x1002_0000 == 0x4444_5542
    li      t0, 0x10020000
    lwu     t1, 0(t0)
    li      t2, 0x44445542
    bne     t1, t2, 1f
    li      s2, 1
1:
    // 2. Check DitDahA1StressGen CTRL reset value @ 0x1001_0000 == 0x0014_0000
    //    and arm PLIC src 2 (StressGen IRQ 0)
    li      t0, 0x10010000
    ld      t1, 0(t0)
    li      t2, 0x00140000
    bne     t1, t2, skip_plic

    // PLIC @ 0x0c00_0000: priority[2] = 1, enable[ctx0] |= (1<<2), threshold[ctx0] = 0
    li      t3, 0x0c000000
    li      t4, 1
    sw      t4, 0x08(t3)        // priority[2] = 1
    li      t5, 0x0c002000
    li      t4, (1 << 2)
    sw      t4, 0(t5)           // enable ctx 0 src 2
    li      t5, 0x0c200000
    sw      zero, 0(t5)         // threshold ctx 0 = 0

    // Trigger StressGen IRQ line 0 (enableIrq=1)
    li      t4, 0x00140002
    sd      t4, 0x00(t0)        // CTRL.enableIrq = 1

skip_plic:
    // 3. Arm CLINT timer: mtimecmp = mtime + 50
    li      t0, 0x0200BFF8
    ld      t1, 0(t0)
    addi    t1, t1, 50
    li      t2, 0x02004000
    sd      t1, 0(t2)

    // Enable MEIE (bit 11) + MTIE (bit 7) and MIE (bit 3)
    li      t0, (1 << 11) | (1 << 7)
    csrs    mie, t0
    li      t0, (1 << 3)
    csrs    mstatus, t0

wait_all:
    beqz    s0, wait_all
    beqz    s1, wait_all

    beqz    s4, fail_banner
    beqz    s2, fail_banner
    la      a0, msg_ok
    call    uart_puts
    j       done_loop

fail_banner:
    la      a0, msg_fail
    call    uart_puts

done_loop:
    wfi
    j       done_loop

    .align 2
trap_handler:
    csrr    t0, mcause
    li      t1, 1
    slli    t1, t1, 63
    ori     t2, t1, 7           // Machine timer IRQ
    beq     t0, t2, handle_mtip
    ori     t2, t1, 11          // Machine external IRQ
    beq     t0, t2, handle_meip
    j       fail_banner

handle_mtip:
    li      t3, 0x02004000
    li      t4, -1
    sd      t4, 0(t3)
    li      s0, 1
    mret

handle_meip:
    li      t3, 0x0c200004      // PLIC ctx 0 claim/complete
    lwu     t4, 0(t3)           // claim
    li      t5, 2
    bne     t4, t5, fail_banner
    li      t6, 0x10010000
    li      t5, 0x00140000
    sd      t5, 0x00(t6)        // CTRL.enableIrq = 0
    li      t5, 0x0F
    sd      t5, 0x40(t6)        // IRQ_PENDING W1C clear
    sw      t4, 0(t3)           // PLIC complete
    li      s1, 1
    mret

uart_puts:
    li      t2, 0x10000000
1:  lbu     t0, 0(a0)
    beqz    t0, 3f
2:  lwu     t1, 0x14(t2)
    andi    t1, t1, 0x20
    beqz    t1, 2b
    sw      t0, 0x00(t2)
    addi    a0, a0, 1
    j       1b
3:  ret

    .section .rodata
msg_ok:
    .asciz "A3_OK:RVV=1,MTIP=1,PLIC=1,BRIDGE=1\n"
msg_fail:
    .asciz "A3_FAIL\n"
