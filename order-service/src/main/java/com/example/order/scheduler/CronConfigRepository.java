package com.example.order.scheduler;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CronConfigRepository extends JpaRepository<CronConfig, Long> {
    Optional<CronConfig> findByTaskName(String taskName);
    boolean existsByTaskName(String taskName);
}
