/* SPDX-FileCopyrightText: 2026 Huang Rui <vowstar@gmail.com> */
/* SPDX-License-Identifier: MIT */

#include <zephyr/device.h>
#include <zephyr/kernel.h>
#include <zephyr/sys/atomic.h>
#include <zephyr/sys/printk.h>

#define SYNC_ROUNDS 4
#define WORKER_STACK_SIZE 1024
#define WORKER_PRIORITY 5

static K_SEM_DEFINE(ping_sem, 0, 1);
static K_SEM_DEFINE(pong_sem, 0, 1);
static K_MUTEX_DEFINE(shared_lock);

static atomic_t timer_irq_count = ATOMIC_INIT(0);
static volatile uint32_t shared_accum;

static void smoke_timer_expiry(struct k_timer *timer)
{
	ARG_UNUSED(timer);
	atomic_inc(&timer_irq_count);
}

static K_TIMER_DEFINE(smoke_timer, smoke_timer_expiry, NULL);

static void worker_entry(void *p1, void *p2, void *p3)
{
	ARG_UNUSED(p1);
	ARG_UNUSED(p2);
	ARG_UNUSED(p3);

	for (int round = 1; round <= SYNC_ROUNDS; round++) {
		k_sem_take(&ping_sem, K_FOREVER);
		k_mutex_lock(&shared_lock, K_FOREVER);
		shared_accum += (uint32_t)(round * 10);
		k_mutex_unlock(&shared_lock);
		k_sem_give(&pong_sem);
	}
}

K_THREAD_DEFINE(smoke_worker, WORKER_STACK_SIZE, worker_entry,
		NULL, NULL, NULL, WORKER_PRIORITY, 0, 0);

int main(void)
{
	const struct device *console_dev = DEVICE_DT_GET(DT_CHOSEN(zephyr_console));
	int64_t t0;
	int64_t t1;
	atomic_val_t irqs;
	uint32_t expected = 0;

	printk("[DITDAH-ZEPHYR-SMOKE] boot board=%s timebase=%uHz console=%s\n",
	       CONFIG_BOARD_TARGET,
	       (unsigned int)sys_clock_hw_cycles_per_sec(),
	       device_is_ready(console_dev) ? "ready" : "not-ready");

	if (!device_is_ready(console_dev)) {
		printk("[DITDAH-ZEPHYR-SMOKE] FAIL console not ready\n");
		return -1;
	}

	/* Verify CLINT machine timer IRQ delivery and tick progression. */
	t0 = k_uptime_ticks();
	k_timer_start(&smoke_timer, K_TICKS(1), K_TICKS(1));
	k_sleep(K_TICKS(3));
	k_timer_stop(&smoke_timer);
	t1 = k_uptime_ticks();
	irqs = atomic_get(&timer_irq_count);

	/* Verify preemptive multi-thread semaphore and mutex synchronization. */
	for (int round = 1; round <= SYNC_ROUNDS; round++) {
		k_mutex_lock(&shared_lock, K_FOREVER);
		shared_accum += (uint32_t)round;
		k_mutex_unlock(&shared_lock);
		expected += (uint32_t)(round * 11);
		k_sem_give(&ping_sem);
		k_sem_take(&pong_sem, K_FOREVER);
	}

	if ((t1 <= t0) || (irqs < 2) || (shared_accum != expected)) {
		printk("[DITDAH-ZEPHYR-SMOKE] FAIL dt=%lld irqs=%ld accum=%u expected=%u\n",
		       (long long)(t1 - t0),
		       (long)irqs,
		       (unsigned int)shared_accum,
		       (unsigned int)expected);
		return -1;
	}

	printk("[DITDAH-ZEPHYR-SMOKE] board=%s dt=%lld irqs=%ld sync=%u PASS\n",
	       CONFIG_BOARD_TARGET,
	       (long long)(t1 - t0),
	       (long)irqs,
	       (unsigned int)shared_accum);
	return 0;
}
