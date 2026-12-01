package com.example.batch.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class BatchTriggerScheduler {

    @Value("${app.customer.csv-path}")
    private String csvPath;

    private final JobLauncher jobLauncher;
    private final Job parameterizedImportJob;

    /**
     * Triggers the CSV import batch job every day at 3:00 AM.
     * The actual processing is done by Spring Batch, not by this scheduler.
     *
     * NOTE: "0 * * * * ?" means EVERY MINUTE. The expression below is the
     * correct daily 03:00 schedule.
     */
    @Scheduled(cron = "0 0 3 * * ?")
    @SchedulerLock(
            name = "dailyCsvImportTrigger",
            lockAtMostFor = "5m",
            lockAtLeastFor = "10s"
    )
    public void triggerDailyImport() {
        String today = LocalDate.now().toString();
//        String inputFile = "/data/imports/customers-" + today + ".csv";
        String inputFile = csvPath;

        log.info("Triggering daily CSV import for {}", inputFile);

        try {
            JobParameters params = new JobParametersBuilder()
                    .addString("inputFile", inputFile)
                    .addString("batchDate", today)
                    .addString("runId", UUID.randomUUID().toString(), true)
                    .toJobParameters();

            jobLauncher.run(parameterizedImportJob, params);
            log.info("Daily import job launched successfully");

        } catch (Exception e) {
            log.error("Failed to launch daily import job", e);
            // In production, send alert to PagerDuty/Slack
        }
    }
}