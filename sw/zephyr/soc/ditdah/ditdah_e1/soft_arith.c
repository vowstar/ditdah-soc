/* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> */
/* SPDX-License-Identifier: MIT */

#include <stdint.h>

static uint32_t udivmod32(uint32_t dividend, uint32_t divisor, uint32_t *remainder)
{
	uint32_t quotient = 0;
	uint32_t partial = 0;

	if (divisor == 0U) {
		if (remainder != 0) {
			*remainder = dividend;
		}
		return 0xffffffffU;
	}

	for (int bit = 31; bit >= 0; bit--) {
		partial = (partial << 1) | ((dividend >> bit) & 1U);
		if (partial >= divisor) {
			partial -= divisor;
			quotient |= 1U << bit;
		}
	}

	if (remainder != 0) {
		*remainder = partial;
	}
	return quotient;
}

static uint64_t udivmod64(uint64_t dividend, uint64_t divisor, uint64_t *remainder)
{
	uint64_t quotient = 0;
	uint64_t partial = 0;

	if (divisor == 0ULL) {
		if (remainder != 0) {
			*remainder = dividend;
		}
		return ~0ULL;
	}

	for (int bit = 63; bit >= 0; bit--) {
		partial = (partial << 1) | ((dividend >> bit) & 1ULL);
		if (partial >= divisor) {
			partial -= divisor;
			quotient |= 1ULL << bit;
		}
	}

	if (remainder != 0) {
		*remainder = partial;
	}
	return quotient;
}

uint32_t __udivsi3(uint32_t dividend, uint32_t divisor)
{
	return udivmod32(dividend, divisor, 0);
}

uint32_t __umodsi3(uint32_t dividend, uint32_t divisor)
{
	uint32_t rem = 0;

	(void)udivmod32(dividend, divisor, &rem);
	return rem;
}

int32_t __divsi3(int32_t dividend, int32_t divisor)
{
	uint32_t neg = 0;
	uint32_t ud = (dividend < 0) ? (neg ^= 1U, (uint32_t)(-(int64_t)dividend)) : (uint32_t)dividend;
	uint32_t uv = (divisor < 0) ? (neg ^= 1U, (uint32_t)(-(int64_t)divisor)) : (uint32_t)divisor;
	uint32_t q = udivmod32(ud, uv, 0);

	return neg ? (int32_t)(-(int64_t)q) : (int32_t)q;
}

int32_t __modsi3(int32_t dividend, int32_t divisor)
{
	uint32_t neg = (dividend < 0) ? 1U : 0U;
	uint32_t ud = neg ? (uint32_t)(-(int64_t)dividend) : (uint32_t)dividend;
	uint32_t uv = (divisor < 0) ? (uint32_t)(-(int64_t)divisor) : (uint32_t)divisor;
	uint32_t rem = 0;

	(void)udivmod32(ud, uv, &rem);
	return neg ? (int32_t)(-(int64_t)rem) : (int32_t)rem;
}

uint64_t __udivmoddi4(uint64_t dividend, uint64_t divisor, uint64_t *remainder)
{
	return udivmod64(dividend, divisor, remainder);
}

uint64_t __udivdi3(uint64_t dividend, uint64_t divisor)
{
	return udivmod64(dividend, divisor, 0);
}

uint64_t __umoddi3(uint64_t dividend, uint64_t divisor)
{
	uint64_t rem = 0;

	(void)udivmod64(dividend, divisor, &rem);
	return rem;
}

int64_t __divdi3(int64_t dividend, int64_t divisor)
{
	uint32_t neg = 0;
	uint64_t ud = (dividend < 0) ? (neg ^= 1U, 0ULL - (uint64_t)dividend) : (uint64_t)dividend;
	uint64_t uv = (divisor < 0) ? (neg ^= 1U, 0ULL - (uint64_t)divisor) : (uint64_t)divisor;
	uint64_t q = udivmod64(ud, uv, 0);

	return neg ? (int64_t)(0ULL - q) : (int64_t)q;
}

int64_t __moddi3(int64_t dividend, int64_t divisor)
{
	uint32_t neg = (dividend < 0) ? 1U : 0U;
	uint64_t ud = neg ? (0ULL - (uint64_t)dividend) : (uint64_t)dividend;
	uint64_t uv = (divisor < 0) ? (0ULL - (uint64_t)divisor) : (uint64_t)divisor;
	uint64_t rem = 0;

	(void)udivmod64(ud, uv, &rem);
	return neg ? (int64_t)(0ULL - rem) : (int64_t)rem;
}

uint64_t __ashldi3(uint64_t val, int count)
{
	uint32_t lo = (uint32_t)val;
	uint32_t hi = (uint32_t)(val >> 32);

	if (count == 0) {
		return val;
	}
	if (count >= 32) {
		return ((uint64_t)(lo << (count - 32))) << 32;
	}
	hi = (hi << count) | (lo >> (32 - count));
	lo <<= count;
	return ((uint64_t)hi << 32) | lo;
}

uint64_t __lshrdi3(uint64_t val, int count)
{
	uint32_t lo = (uint32_t)val;
	uint32_t hi = (uint32_t)(val >> 32);

	if (count == 0) {
		return val;
	}
	if (count >= 32) {
		return (uint64_t)(hi >> (count - 32));
	}
	lo = (lo >> count) | (hi << (32 - count));
	hi >>= count;
	return ((uint64_t)hi << 32) | lo;
}

int64_t __ashrdi3(int64_t val, int count)
{
	uint32_t lo = (uint32_t)val;
	int32_t hi = (int32_t)((uint64_t)val >> 32);

	if (count == 0) {
		return val;
	}
	if (count >= 32) {
		int32_t nlo = hi >> (count - 32);
		int32_t nhi = hi >> 31;

		return (int64_t)(((uint64_t)(uint32_t)nhi << 32) | (uint32_t)nlo);
	}
	lo = (lo >> count) | ((uint32_t)hi << (32 - count));
	hi >>= count;
	return (int64_t)(((uint64_t)(uint32_t)hi << 32) | lo);
}

int __clzsi2(uint32_t val)
{
	int count = 0;

	if (val == 0U) {
		return 32;
	}
	for (uint32_t bit = 0x80000000U; (val & bit) == 0U; bit >>= 1) {
		count++;
	}
	return count;
}

int __ctzsi2(uint32_t val)
{
	int count = 0;

	if (val == 0U) {
		return 32;
	}
	while ((val & 1U) == 0U) {
		val >>= 1;
		count++;
	}
	return count;
}

int __popcountsi2(uint32_t val)
{
	int count = 0;

	while (val != 0U) {
		count += (int)(val & 1U);
		val >>= 1;
	}
	return count;
}

int __clzdi2(uint64_t val)
{
	uint32_t hi = (uint32_t)(val >> 32);

	if (hi != 0U) {
		return __clzsi2(hi);
	}
	return 32 + __clzsi2((uint32_t)val);
}

int __ctzdi2(uint64_t val)
{
	uint32_t lo = (uint32_t)val;

	if (lo != 0U) {
		return __ctzsi2(lo);
	}
	return 32 + __ctzsi2((uint32_t)(val >> 32));
}

int __ffssi2(uint32_t val)
{
	if (val == 0U) {
		return 0;
	}
	return __ctzsi2(val) + 1;
}

int __ffsdi2(uint64_t val)
{
	if (val == 0ULL) {
		return 0;
	}
	return __ctzdi2(val) + 1;
}

uint64_t __muldi3(uint64_t a, uint64_t b)
{
	uint32_t a_lo = (uint32_t)a;
	uint32_t a_hi = (uint32_t)(a >> 32);
	uint32_t b_lo = (uint32_t)b;
	uint32_t b_hi = (uint32_t)(b >> 32);
	uint32_t lo;
	uint32_t hi;

	/* Uses RV32 Zmmul MUL/MULHU when available. */
	lo = a_lo * b_lo;
	__asm__ volatile("mulhu %0, %1, %2" : "=r"(hi) : "r"(a_lo), "r"(b_lo));
	hi += (a_lo * b_hi) + (a_hi * b_lo);
	return (((uint64_t)hi) << 32) | lo;
}

/*
 * Weak no-FP stubs so --whole-archive references from unused libc/timeutil
 * float helpers do not pull incompatible ilp32 objects from libgcc.a before
 * --gc-sections removes them.
 */
#define WEAK_STUB __attribute__((weak))

WEAK_STUB float __addsf3(float a, float b) { (void)a; (void)b; return 0.0f; }
WEAK_STUB float __subsf3(float a, float b) { (void)a; (void)b; return 0.0f; }
WEAK_STUB float __mulsf3(float a, float b) { (void)a; (void)b; return 0.0f; }
WEAK_STUB float __divsf3(float a, float b) { (void)a; (void)b; return 0.0f; }
WEAK_STUB int __eqsf2(float a, float b) { (void)a; (void)b; return 0; }
WEAK_STUB int __nesf2(float a, float b) { (void)a; (void)b; return 0; }
WEAK_STUB int __ltsf2(float a, float b) { (void)a; (void)b; return 0; }
WEAK_STUB int __gtsf2(float a, float b) { (void)a; (void)b; return 0; }
WEAK_STUB double __adddf3(double a, double b) { (void)a; (void)b; return 0.0; }
WEAK_STUB double __subdf3(double a, double b) { (void)a; (void)b; return 0.0; }
WEAK_STUB double __muldf3(double a, double b) { (void)a; (void)b; return 0.0; }
WEAK_STUB double __divdf3(double a, double b) { (void)a; (void)b; return 0.0; }
WEAK_STUB int __eqdf2(double a, double b) { (void)a; (void)b; return 0; }
WEAK_STUB int __ltdf2(double a, double b) { (void)a; (void)b; return 0; }
WEAK_STUB double __extendsfdf2(float a) { (void)a; return 0.0; }
WEAK_STUB float __truncdfsf2(double a) { (void)a; return 0.0f; }
WEAK_STUB int64_t __fixdfdi(double a) { (void)a; return 0; }
WEAK_STUB uint64_t __fixunsdfdi(double a) { (void)a; return 0; }
WEAK_STUB double __floatdidf(int64_t a) { (void)a; return 0.0; }
WEAK_STUB double __floatundidf(uint64_t a) { (void)a; return 0.0; }
WEAK_STUB double __floatunsidf(uint32_t a) { (void)a; return 0.0; }

/* DitDah-E1 clears MTIP/MEIP at the peripheral/CLINT; mip is read-only. */
void __soc_handle_irq(unsigned long mcause)
{
	(void)mcause;
}
