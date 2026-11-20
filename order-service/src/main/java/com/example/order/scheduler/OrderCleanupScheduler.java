package com.example.order.scheduler;

import com.example.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Component
@RequiredArgsConstructor
@Slf4j
public class OrderCleanupScheduler {

    private final OrderRepository orderRepository;

    /**
     * Cancels orders that have been in PENDING status for more than 24 hours.
     * Runs every day at 2:00 AM server time.
     *
     * Cron expression: second minute hour day-of-month month day-of-week
     * "0 0 2 * * ?" = at 02:00:00 every day
     */

//    Critical problem: Since we are using both @schedulesd as well as SchedulingConfigurer
//    are active same time for the same method (i.e. cancelStaleOrders)
//    hence the task runs twice
//    so we are removing @Scheduled(cron = "0 0 2 * * ?")
//    @Scheduled(cron = "0 0 2 * * ?")
    @SchedulerLock(
            name = "cancelStaleOrders",
            lockAtMostFor = "15m",    // Release if task hangs longer than 15 min
            lockAtLeastFor = "14m"    // Prevent re-execution within the same window
    )
    public void cancelStaleOrders() {
        log.info("Starting stale order cleanup...");

        Instant cutoff = Instant.now().minus(24, ChronoUnit.HOURS);
        int cancelled = orderRepository.cancelStaleOrders(cutoff);

        log.info("Stale order cleanup complete. Cancelled {} orders.", cancelled);
    }

    /**
     * Health heartbeat every 30 seconds.
     * Uses fixedDelay to prevent overlap.
     */
    @Scheduled(fixedDelay = 30_000)
    @SchedulerLock(name = "heartbeat", lockAtMostFor = "25s", lockAtLeastFor = "20s")
    public void heartbeat() {
        log.debug("Scheduler heartbeat at {}", Instant.now());
    }
}