package com.example.order.controller;

import com.example.order.scheduler.CronConfig;
import com.example.order.scheduler.CronConfigRepository;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/cron")
@RequiredArgsConstructor
public class AdminCronController {

    private final CronConfigRepository cronConfigRepository;

    @GetMapping
    public List<CronConfig> list() {
        return cronConfigRepository.findAll();
    }

    @PutMapping("/{taskName}")
    public ResponseEntity<CronConfig> update(
            @PathVariable String taskName,
            @RequestBody UpdateCronRequest request) {

        // Reject malformed cron expressions — otherwise the DynamicScheduler
        // trigger throws on the next fire and the task stops running entirely.
        if (!CronExpression.isValidExpression(request.cronExpression())) {
            throw new IllegalArgumentException(
                    "Invalid cron expression: " + request.cronExpression());
        }

        CronConfig config = cronConfigRepository.findByTaskName(taskName)
                .orElseThrow(() -> new IllegalArgumentException("Task not found: " + taskName));

        config.setCronExpression(request.cronExpression());
        config.setEnabled(request.enabled());
        CronConfig saved = cronConfigRepository.save(config);

        return ResponseEntity.ok(saved);
    }

    public record UpdateCronRequest(
            @NotBlank String cronExpression,
            boolean enabled
    ) {}
}