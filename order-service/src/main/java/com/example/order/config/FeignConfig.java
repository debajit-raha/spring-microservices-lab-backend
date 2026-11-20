package com.example.order.config;

import feign.Logger;
import feign.RequestInterceptor;
import feign.Retryer;
import feign.codec.ErrorDecoder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FeignConfig {

    /**
     * Propagates the correlation ID from the incoming request to outgoing Feign calls.
     * Preserves distributed tracing across service boundaries.
     */
    @Bean
    public RequestInterceptor correlationIdInterceptor() {
        return template -> {
            var request = org.springframework.web.context.request.RequestContextHolder
                    .getRequestAttributes();
            if (request instanceof org.springframework.web.context.request.ServletRequestAttributes attrs) {
                String correlationId = attrs.getRequest()
                        .getHeader("X-Correlation-ID");
                if (correlationId != null) {
                    template.header("X-Correlation-ID", correlationId);
                }
            }
        };
    }

    /**
     * Feign's default error decoder throws FeignException for all non-2xx responses.
     * We keep that behavior — the GlobalExceptionHandler translates specific
     * subclasses (FeignException.NotFound, FeignException.ServiceUnavailable) into
     * meaningful HTTP responses for the client.
     */
    @Bean
    public ErrorDecoder errorDecoder() {
        return new ErrorDecoder.Default();
    }

    /**
     * Retry on connection failures only — not on 4xx/5xx HTTP responses.
     * Retrying a 400 or 404 wastes time; the answer will be the same.
     */
    @Bean
    public Retryer retryer() {
        return new Retryer.Default(100, 500, 2); // 100ms initial, 500ms max, 2 attempts
    }

    /**
     * FULL logging is verbose — use it only in local/dev environments.
     * Set feign.client.config.default.loggerLevel in application.yml to control per-profile.
     */
    @Bean
    public Logger.Level feignLoggerLevel() {
        return Logger.Level.BASIC;
    }
}