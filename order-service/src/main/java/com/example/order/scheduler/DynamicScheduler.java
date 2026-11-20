package com.example.order.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@RequiredArgsConstructor
@Slf4j
public class DynamicScheduler implements SchedulingConfigurer {

    private static final String TASK_NAME = "cancelStaleOrders";

    private final CronConfigRepository cronConfigRepository;
    private final OrderCleanupScheduler orderCleanupScheduler;

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        taskRegistrar.addTriggerTask(
                // The task to run
                () -> {
                    CronConfig config = cronConfigRepository.findByTaskName(TASK_NAME)
                            .orElse(null);
                    if (config == null || !config.isEnabled()) {
                        log.debug("Skipping {}: disabled or not configured", TASK_NAME);
                        return;
                    }
                    orderCleanupScheduler.cancelStaleOrders();
                },
                // The trigger that decides WHEN to run
                triggerContext -> {
                    CronConfig config = cronConfigRepository.findByTaskName(TASK_NAME)
                            .orElseThrow(() -> new IllegalStateException(
                                    "Missing cron_config row for task: " + TASK_NAME));

                    log.debug("Next execution of {} based on cron '{}'",
                            TASK_NAME, config.getCronExpression());

                    return new CronTrigger(config.getCronExpression())
                            .nextExecution(triggerContext);
                }
        );
    }
}