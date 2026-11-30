package com.example.gateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Ensures every request that enters the system has an X-Correlation-ID.
 *
 * BEFORE this filter existed, the only correlation code was FeignConfig, which
 * merely FORWARDS an inbound X-Correlation-ID if a client had already set it.
 * Nothing generated one. So a normal request (no header) produced null and the
 * downstream Feign call propagated nothing, making cross-service correlation
 * impossible.
 *
 * This filter:
 *   1. reads X-Correlation-ID, or generates a UUID if absent,
 *   2. puts it in the SLF4J MDC so it appears in this service's log lines,
 *   3. sets it on the request so FeignConfig forwards it to user-service,
 *   4. echoes it back on the response so the client can trace the request.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-ID";
    public static final String MDC_KEY = "correlationId";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        String correlationId = request.getHeader(HEADER);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }

        MDC.put(MDC_KEY, correlationId);
        response.setHeader(HEADER, correlationId);

        try {
            filterChain.doFilter(new CorrelationIdRequestWrapper(request, correlationId), response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    /** Wraps the request so getHeader("X-Correlation-ID") returns the generated value. */
    private static final class CorrelationIdRequestWrapper
            extends jakarta.servlet.http.HttpServletRequestWrapper {

        private final String correlationId;

        private CorrelationIdRequestWrapper(HttpServletRequest request, String correlationId) {
            super(request);
            this.correlationId = correlationId;
        }

        @Override
        public String getHeader(String name) {
            if (HEADER.equalsIgnoreCase(name)) {
                return correlationId;
            }
            return super.getHeader(name);
        }
    }
}