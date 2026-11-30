package com.example.batch.controller;

import com.example.batch.dto.JobExecutionDetail;
import com.example.batch.dto.JobExecutionSummary;
import com.example.batch.dto.StagingRecord;
import com.example.batch.repository.CustomerStagingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobInstance;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.explore.JobExplorer;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/batch")
@RequiredArgsConstructor
@Slf4j
public class JobLauncherController {

    private final JobLauncher jobLauncher; // Write side (trigger jobs)
    private final JobExplorer jobExplorer; // Read side (Queries history)
    private final Job importCustomerJob;
    private final Job parameterizedImportJob;
    private final CustomerStagingRepository stagingRepository;

    // ── Trigger endpoints ────────────────────────────────
    @PostMapping("/import-customers")
    public ResponseEntity<Map<String, Object>> launchImport() throws Exception {
        JobParameters params = new JobParametersBuilder()
                .addString("runId", UUID.randomUUID().toString(), true)
                .toJobParameters();

        JobExecution execution = jobLauncher.run(importCustomerJob, params);
        log.info("Launched importCustomerJob executionId={}", execution.getId());

        return ResponseEntity.accepted().body(Map.of(
                "executionId", execution.getId(),
                "jobName", execution.getJobInstance().getJobName(),
                "status", execution.getStatus().name(),
                "message", "Job started"
        ));
    }

    @PostMapping("/parameterized-import")
    public ResponseEntity<Map<String, Object>> launchParameterized(
            @RequestParam String inputFile,
            @RequestParam String batchDate) throws Exception {

        JobParameters params = new JobParametersBuilder()
                .addString("inputFile", inputFile)
                .addString("batchDate", batchDate)
                .addString("runId", UUID.randomUUID().toString(), true)
                .toJobParameters();

        JobExecution execution = jobLauncher.run(parameterizedImportJob, params);
        log.info("Launched parameterizedImportJob executionId={} inputFile={}",
                execution.getId(), inputFile);

        return ResponseEntity.accepted().body(Map.of(
                "executionId", execution.getId(),
                "jobName", execution.getJobInstance().getJobName(),
                "status", execution.getStatus().name(),
                "message", "Job started"
        ));
    }

    // ── Read endpoints ───────────────────────────────────
    @GetMapping("/executions")
    public List<JobExecutionSummary> listExecutions() {
        List<JobExecutionSummary> result = new ArrayList<>();

        for (String jobName : jobExplorer.getJobNames()) {
            List<JobInstance> instances = jobExplorer.getJobInstances(jobName, 0, 50);
            for (JobInstance instance : instances) {
                for (JobExecution exec : jobExplorer.getJobExecutions(instance)) {
                    result.add(new JobExecutionSummary(
                            exec.getId(),
                            instance.getJobName(),
                            exec.getStatus().name(),
                            exec.getStartTime(),    // ← LocalDateTime, direct pass
                            exec.getEndTime(),      // ← LocalDateTime, direct pass
                            exec.getExitStatus().getExitCode()
                    ));
                }
            }
        }

        result.sort(Comparator.comparing(
                JobExecutionSummary::startTime,
                Comparator.nullsLast(Comparator.reverseOrder())
        ));

        return result.stream().limit(100).toList();
    }

    @GetMapping("/executions/{executionId}")
    public ResponseEntity<JobExecutionDetail> getExecution(@PathVariable Long executionId) {
        JobExecution execution = jobExplorer.getJobExecution(executionId);
        if (execution == null) {
            return ResponseEntity.notFound().build();
        }

        List<JobExecutionDetail.StepSummary> steps = execution.getStepExecutions().stream()
                .map(this::toStepSummary)
                .toList();

        Map<String, String> parameters = new LinkedHashMap<>();
        execution.getJobParameters().getParameters().forEach((k, v) ->
                parameters.put(k, v.getValue() == null ? "" : v.getValue().toString()));

        JobExecutionDetail detail = new JobExecutionDetail(
                execution.getId(),
                execution.getJobInstance().getJobName(),
                execution.getStatus().name(),
                execution.getCreateTime(),     // ← LocalDateTime
                execution.getStartTime(),      // ← LocalDateTime
                execution.getEndTime(),        // ← LocalDateTime
                execution.getExitStatus().getExitCode(),
                execution.getExitStatus().getExitDescription(),
                steps,
                parameters
        );

        return ResponseEntity.ok(detail);
    }

    @GetMapping("/staging")
    public List<StagingRecord> listStaging(
            @RequestParam(defaultValue = "50") int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 500);
        return stagingRepository
                .findAllByOrderByImportedAtDesc(PageRequest.of(0, safeLimit))
                .stream()
                .map(s -> new StagingRecord(
                        s.getId(),
                        s.getFullName(),
                        s.getEmail(),
                        s.getPhone(),
                        s.getImportedAt()
                ))
                .toList();
    }

    @DeleteMapping("/staging")
    public ResponseEntity<Void> clearStaging() {
        long count = stagingRepository.count();
        stagingRepository.deleteAll();
        log.info("Cleared {} staging records", count);
        return ResponseEntity.noContent().build();
    }

    // ── Helper ───────────────────────────────────────────
    private JobExecutionDetail.StepSummary toStepSummary(StepExecution step) {
        return new JobExecutionDetail.StepSummary(
                step.getId(),
                step.getStepName(),
                step.getStatus().name(),
                step.getReadCount(),
                step.getWriteCount(),
                step.getCommitCount(),
                step.getRollbackCount(),
                step.getReadSkipCount() + step.getWriteSkipCount() + step.getProcessSkipCount(),
                step.getExitStatus().getExitCode()
        );
    }
}