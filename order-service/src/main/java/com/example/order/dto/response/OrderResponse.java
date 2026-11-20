package com.example.order.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        UUID userId,
        String product,
        BigDecimal amount,
        String status,
        Instant createdAt
) {}