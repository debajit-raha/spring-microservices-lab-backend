package com.example.batch.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record JobExecutionDetail(
        Long executionId,
        String jobName,
        String status,
        LocalDateTime createTime,
        LocalDateTime startTime,
        LocalDateTime endTime,
        String exitCode,
        String exitMessage,
        List<StepSummary> steps,
        Map<String, String> parameters
) {
    public record StepSummary(
            Long stepExecutionId,
            String stepName,
            String status,
            long readCount,
            long writeCount,
            long commitCount,
            long rollbackCount,
            long skipCount,
            String exitCode
    ) {}
}