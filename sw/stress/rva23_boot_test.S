// SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com>
// SPDX-License-Identifier: MIT
//
// Bare-metal RV64GCBV RVA23S64 smoke test for DitDah-A1 on XCVU13P + DDR4:
//   - Checks BootROM arguments (a0 = mhartid == 0, a1 = DTB with FDT magic)
//   - Verifies DDR4 read/write & cache coherence
//   - Verifies RV64A LR.D / SC.D (both success & invalidated failure) via AxiExclMonitor
//   - Verifies RVV 1.0 (VLEN=256, vlenb==32, vle64.v + vadd.vv + vse64.v)
//   - Verifies CLINT mtime (0x0200_BFF8) increments
//   - Prints proof banner over NS16550A UART (0x1000_0000, reg-shift=2)

    .section .text.init, "ax"
    .global _start
    .option norelax

_start:
    // Save BootROM args: s0 = mhartid (a0), s1 = dtb_addr (a1)
    mv      s0, a0
    mv      s1, a1

    // Set up trap handler so any unexpected fault reports TRAP=... on UART
    la      t0, trap_handler
    csrw    mtvec, t0

    // Set stack pointer at 0x8002_0000 (128 KiB above load base)
    li      sp, 0x80020000

    // Initialize NS16550A UART at 0x1000_0000 (50 MHz / (16 * 27) = 115740 baud, 8N1)
    li      s2, 0x10000000
    li      t0, 0x00
    sw      t0, 0x04(s2)        // IER = 0 (polling)
    li      t0, 0x83
    sw      t0, 0x0c(s2)        // LCR = DLAB | 8N1
    li      t0, 27
    sw      t0, 0x00(s2)        // DLL = 27
    li      t0, 0x00
    sw      t0, 0x04(s2)        // DLM = 0
    li      t0, 0x03
    sw      t0, 0x0c(s2)        // LCR = 8N1 (DLAB=0)
    li      t0, 0x07
    sw      t0, 0x08(s2)        // FCR = enable & reset FIFOs

    // Test 1: Check DTB magic (FDT_MAGIC = 0xD00DFEED big-endian -> 0xEDFE0DD0 LE)
    li      s3, 0               // s3 = dtb_ok
    lwu     t0, 0(s1)
    li      t1, 0xedfe0dd0
    bne     t0, t1, 1f
    li      s3, 1
1:

    // Test 2: RV64A LR.D / SC.D (success + invalidated failure) in DDR4 @ 0x8001_0000
    li      s4, 0               // s4 = lrsc_ok
    li      t2, 0x80010000
    li      t0, 0x1122334455667788
    sd      t0, 0(t2)
    fence   rw, rw

    // 2a. Valid LR.D -> SC.D must succeed (t3 == 0) and store new value
    lr.d    t1, (t2)
    bne     t1, t0, lrsc_done
    li      t4, 0xa5a5a5a55a5a5a5a
    sc.d    t3, t4, (t2)
    bnez    t3, lrsc_done
    ld      t5, 0(t2)
    bne     t5, t4, lrsc_done

    // 2b. LR.D -> intervening SD to same 64B granule -> SC.D must FAIL (t3 != 0)
    lr.d    t1, (t2)
    li      t0, 0x0123456789abcdef
    sd      t0, 8(t2)
    li      t5, 0xdeadbeefcafebabe
    sc.d    t3, t5, (t2)
    beqz    t3, lrsc_done       // fail if SC unexpectedly succeeded
    ld      t1, 0(t2)
    bne     t1, t4, lrsc_done   // memory must remain unchanged
    li      s4, 1
lrsc_done:

    // Test 3: RVV 1.0 (VLEN=256, vlenb==32, vle64.v + vadd.vv + vse64.v)
    li      s5, 0               // s5 = rvv_ok
    li      t0, (1 << 9) | (1 << 13)   // mstatus.VS = Initial, mstatus.FS = Initial
    csrs    mstatus, t0

    csrr    s6, vlenb           // s6 = vlenb (expect 32)
    li      t0, 32
    bne     s6, t0, rvv_done

    // Prepare 2 input vectors (4 x uint64) in DDR4 @ 0x8001_0100 & 0x8001_0140
    li      t2, 0x80010100
    li      t3, 0x80010140
    li      t4, 0x80010180

    li      t0, 10
    sd      t0, 0(t2)
    li      t0, 20
    sd      t0, 8(t2)
    li      t0, 30
    sd      t0, 16(t2)
    li      t0, 40
    sd      t0, 24(t2)

    li      t0, 100
    sd      t0, 0(t3)
    li      t0, 200
    sd      t0, 8(t3)
    li      t0, 300
    sd      t0, 16(t3)
    li      t0, 400
    sd      t0, 24(t3)

    vsetivli t0, 4, e64, m1, ta, ma
    li      t1, 4
    bne     t0, t1, rvv_done
    vle64.v v1, (t2)
    vle64.v v2, (t3)
    vadd.vv v3, v1, v2
    vse64.v v3, (t4)
    fence   rw, rw

    // Verify outputs: 110, 220, 330, 440
    ld      t0, 0(t4)
    li      t1, 110
    bne     t0, t1, rvv_done
    ld      t0, 8(t4)
    li      t1, 220
    bne     t0, t1, rvv_done
    ld      t0, 16(t4)
    li      t1, 330
    bne     t0, t1, rvv_done
    ld      t0, 24(t4)
    li      t1, 440
    bne     t0, t1, rvv_done
    li      s5, 1
rvv_done:

    // Test 4: CLINT mtime (0x0200_BFF8) ticks at 1 MHz (every 50 cpu_clk cycles)
    li      s7, 0               // s7 = mtime_ok
    li      t2, 0x0200bff8
    ld      t0, 0(t2)
    li      t3, 200             // > 50 cycles
2:
    addi    t3, t3, -1
    bnez    t3, 2b
    ld      t1, 0(t2)
    ble     t1, t0, mtime_done
    li      s7, 1
mtime_done:

    // Print results cleanly (and repeat every ~1 s for reliable live capture)
banner_loop:
    // Check if ALL tests passed
    beqz    s3, print_fail
    beqz    s4, print_fail
    beqz    s5, print_fail
    beqz    s7, print_fail
    bnez    s0, print_fail

    la      a0, msg_ok
    jal     ra, uart_puts
    j       delay_next

print_fail:
    la      a0, msg_fail
    jal     ra, uart_puts
    mv      a0, s0
    jal     ra, uart_put_hex_nibble
    mv      a0, s3
    jal     ra, uart_put_hex_nibble
    mv      a0, s4
    jal     ra, uart_put_hex_nibble
    mv      a0, s5
    jal     ra, uart_put_hex_nibble
    mv      a0, s7
    jal     ra, uart_put_hex_nibble
    la      a0, msg_crlf
    jal     ra, uart_puts

delay_next:
    // Wait ~1 second via mtime (1,000,000 ticks @ 1 MHz)
    li      t2, 0x0200bff8
    ld      t0, 0(t2)
    li      t1, 1000000
    add     t0, t0, t1
3:
    ld      t3, 0(t2)
    blt     t3, t0, 3b
    j       banner_loop

trap_handler:
    la      a0, msg_trap
    jal     ra, uart_puts
    csrr    a0, mcause
    jal     ra, uart_put_hex64
    la      a0, msg_mepc
    jal     ra, uart_puts
    csrr    a0, mepc
    jal     ra, uart_put_hex64
    la      a0, msg_crlf
    jal     ra, uart_puts
4:
    j       4b

uart_putc:
    li      t0, 0x10000000
5:
    lwu     t1, 0x14(t0)        // LSR
    andi    t1, t1, 0x20        // THRE
    beqz    t1, 5b
    sw      a0, 0x00(t0)        // THR
    ret

uart_puts:
    addi    sp, sp, -16
    sd      ra, 8(sp)
    sd      s8, 0(sp)
    mv      s8, a0
6:
    lbu     a0, 0(s8)
    beqz    a0, 7f
    jal     ra, uart_putc
    addi    s8, s8, 1
    j       6b
7:
    ld      s8, 0(sp)
    ld      ra, 8(sp)
    addi    sp, sp, 16
    ret

uart_put_hex_nibble:
    andi    a0, a0, 0xf
    li      t0, 10
    blt     a0, t0, 8f
    addi    a0, a0, ('A' - 10)
    j       uart_putc
8:
    addi    a0, a0, '0'
    j       uart_putc

uart_put_hex64:
    addi    sp, sp, -24
    sd      ra, 16(sp)
    sd      s8, 8(sp)
    sd      s9, 0(sp)
    mv      s8, a0
    li      s9, 60
9:
    srl     a0, s8, s9
    jal     ra, uart_put_hex_nibble
    addi    s9, s9, -4
    bgez    s9, 9b
    ld      s9, 0(sp)
    ld      s8, 8(sp)
    ld      ra, 16(sp)
    addi    sp, sp, 24
    ret

    .section .rodata
msg_ok:
    .asciz "DITDAH-A1 RVA23S64 DDR4 BOOT OK [HART=0 DTB=OK LRSC=PASS RVV=256B MTIME=OK]\r\n"
msg_fail:
    .asciz "DITDAH-A1 RVA23S64 BOOT FAIL FLAGS="
msg_trap:
    .asciz "DITDAH-A1 TRAP MCAUSE="
msg_mepc:
    .asciz " MEPC="
msg_crlf:
    .asciz "\r\n"
