package com.example.batch.dto;

import java.time.LocalDateTime;

public record JobExecutionSummary(
        Long executionId,
        String jobName,
        String status,
        LocalDateTime startTime,
        LocalDateTime endTime,
        String exitCode
) {}