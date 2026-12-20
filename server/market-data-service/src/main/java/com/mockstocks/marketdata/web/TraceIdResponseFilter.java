package com.mockstocks.marketdata.web;

import com.mockstocks.common.tracing.TraceKeys;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Adds {@code X-Trace-Id} to every response. Runs inside Spring's tracing filter, so the request's span is current.
 * (Through api-gateway the browser gets the same ID, since the gateway's trace is propagated here.)
 */
@Component
public class TraceIdResponseFilter extends OncePerRequestFilter {

    private final Tracer tracer;

    public TraceIdResponseFilter(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Span span = tracer.currentSpan();
        if (span != null) {
            response.setHeader(TraceKeys.HEADER_TRACE_ID, span.context().traceId());
        }
        chain.doFilter(request, response);
    }
}
