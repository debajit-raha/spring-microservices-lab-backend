package com.example.gateway.filter;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void generatesCorrelationIdWhenMissing_andEchoesHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/users");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenByDownstream = new AtomicReference<>();

        FilterChain chain = (req, res) ->
                seenByDownstream.set(((jakarta.servlet.http.HttpServletRequest) req)
                        .getHeader("X-Correlation-ID"));

        filter.doFilter(request, response, chain);

        String generated = response.getHeader("X-Correlation-ID");
        assertThat(generated).isNotNull().isNotBlank();
        assertThat(seenByDownstream.get()).isEqualTo(generated);
    }

    @Test
    void preservesInboundCorrelationId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/orders");
        request.addHeader("X-Correlation-ID", "abc-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenByDownstream = new AtomicReference<>();

        FilterChain chain = (req, res) ->
                seenByDownstream.set(((jakarta.servlet.http.HttpServletRequest) req)
                        .getHeader("X-Correlation-ID"));

        filter.doFilter(request, response, chain);

        assertThat(response.getHeader("X-Correlation-ID")).isEqualTo("abc-123");
        assertThat(seenByDownstream.get()).isEqualTo("abc-123");
    }
}