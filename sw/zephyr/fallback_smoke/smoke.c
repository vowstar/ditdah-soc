/* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> */
/* SPDX-License-Identifier: MIT */

#include <stdint.h>

#ifndef DITDAH_CPU_NAME
#define DITDAH_CPU_NAME "ditdah_unknown"
#endif

#ifndef DITDAH_HAS_PLIC
#define DITDAH_HAS_PLIC 0
#endif

#define UART_BASE      0x10000000UL
#define UART_THR       (UART_BASE + 0x00UL)
#define UART_IER       (UART_BASE + 0x04UL)
#define UART_FCR       (UART_BASE + 0x08UL)
#define UART_LCR       (UART_BASE + 0x0CUL)
#define UART_MCR       (UART_BASE + 0x10UL)
#define UART_LSR       (UART_BASE + 0x14UL)
#define UART_DLL       (UART_BASE + 0x00UL)
#define UART_DLM       (UART_BASE + 0x04UL)

#define UART_CLK_HZ    40000000UL
#define UART_BAUD      115200UL
#define UART_DIVISOR   ((UART_CLK_HZ + (8UL * UART_BAUD)) / (16UL * UART_BAUD))

#define CLINT_MTIMECMP 0x02004000UL
#define CLINT_MTIME    0x0200BFF8UL

#define PLIC_PRIO(id)  (0x0C000000UL + 4UL * (id))
#define PLIC_EN_M0     0x0C002000UL
#define PLIC_THR_M0    0x0C200000UL

static volatile uint32_t g_timer_irqs;

static inline void mmio_write32(uintptr_t addr, uint32_t val)
{
	*(volatile uint32_t *)addr = val;
}

static inline uint32_t mmio_read32(uintptr_t addr)
{
	return *(volatile uint32_t *)addr;
}

static uint64_t clint_read_mtime(void)
{
#if __riscv_xlen == 64
	return *(volatile uint64_t *)CLINT_MTIME;
#else
	uint32_t hi, lo;

	do {
		hi = mmio_read32(CLINT_MTIME + 4U);
		lo = mmio_read32(CLINT_MTIME);
	} while (mmio_read32(CLINT_MTIME + 4U) != hi);
	return (((uint64_t)hi) << 32) | lo;
#endif
}

static void clint_write_mtimecmp(uint64_t cmp)
{
#if __riscv_xlen == 64
	*(volatile uint64_t *)CLINT_MTIMECMP = cmp;
#else
	mmio_write32(CLINT_MTIMECMP + 4U, 0xFFFFFFFFU);
	mmio_write32(CLINT_MTIMECMP, (uint32_t)cmp);
	mmio_write32(CLINT_MTIMECMP + 4U, (uint32_t)(cmp >> 32));
#endif
}

static void uart_init(void)
{
	mmio_write32(UART_IER, 0x00U);
	mmio_write32(UART_LCR, 0x80U);
	mmio_write32(UART_DLL, (uint32_t)(UART_DIVISOR & 0xFFU));
	mmio_write32(UART_DLM, (uint32_t)((UART_DIVISOR >> 8) & 0xFFU));
	mmio_write32(UART_LCR, 0x03U);
	mmio_write32(UART_FCR, 0x07U);
	mmio_write32(UART_MCR, 0x03U);
}

static void uart_putc(char ch)
{
	while ((mmio_read32(UART_LSR) & 0x20U) == 0U) {
	}
	mmio_write32(UART_THR, (uint32_t)(uint8_t)ch);
}

static void uart_puts(const char *s)
{
	while (*s != '\0') {
		if (*s == '\n') {
			uart_putc('\r');
		}
		uart_putc(*s++);
	}
}

static void uart_put_hex32(uint32_t val)
{
	static const char hex[] = "0123456789abcdef";

	for (int shift = 28; shift >= 0; shift -= 4) {
		uart_putc(hex[(val >> shift) & 0xFU]);
	}
}

void smoke_trap_handler(uintptr_t mcause, uintptr_t mepc)
{
	const uintptr_t irq_bit = ((uintptr_t)1) << (__riscv_xlen - 1);

	(void)mepc;
	if (mcause == (irq_bit | 7U)) {
		g_timer_irqs++;
		if (g_timer_irqs >= 2U) {
			clint_write_mtimecmp(~0ULL);
		} else {
			clint_write_mtimecmp(clint_read_mtime() + 500ULL);
		}
	}
}

void smoke_main(void)
{
	uart_init();
	uart_puts("[DITDAH-BAREMETAL-SMOKE] boot cpu=");
	uart_puts(DITDAH_CPU_NAME);
	uart_puts("\n");

#if DITDAH_HAS_PLIC
	mmio_write32(PLIC_THR_M0, 0U);
	mmio_write32(PLIC_PRIO(1), 1U);
	mmio_write32(PLIC_EN_M0, 0U);
	if (mmio_read32(PLIC_PRIO(1)) != 1U) {
		uart_puts("[DITDAH-BAREMETAL-SMOKE] FAIL plic_prio\n");
		return;
	}
#endif

	/* Arm CLINT machine timer for 2 interrupts (500 us each at 1 MHz). */
	uint64_t t0 = clint_read_mtime();

	clint_write_mtimecmp(t0 + 500ULL);
	__asm__ volatile("csrs mie, %0" :: "r"(1UL << 7));
	__asm__ volatile("csrs mstatus, %0" :: "r"(1UL << 3));

	while (g_timer_irqs < 2U) {
		__asm__ volatile("wfi");
	}
	__asm__ volatile("csrc mstatus, %0" :: "r"(1UL << 3));

	uart_puts("[DITDAH-BAREMETAL-SMOKE] cpu=");
	uart_puts(DITDAH_CPU_NAME);
	uart_puts(" irqs=0x");
	uart_put_hex32(g_timer_irqs);
	uart_puts(" PASS\n");
}
