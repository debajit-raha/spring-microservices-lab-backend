package com.example.batch.dto;

import java.time.Instant;

public record StagingRecord(
        Long id,
        String fullName,
        String email,
        String phone,
        Instant importedAt
) {}