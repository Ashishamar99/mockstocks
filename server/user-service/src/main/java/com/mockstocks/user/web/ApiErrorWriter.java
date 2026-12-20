package com.mockstocks.user.web;

import com.mockstocks.common.model.ApiError;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;

/** Builds ApiError bodies (with the trace ID) for controllers and for Spring Security's 401/403 handlers. */
@Component
public class ApiErrorWriter {

    private final Tracer tracer;
    private final JsonMapper json;

    public ApiErrorWriter(Tracer tracer, JsonMapper json) {
        this.tracer = tracer;
        this.json = json;
    }

    public ApiError build(HttpStatus status, String message, String path) {
        Span span = tracer.currentSpan();
        return new ApiError(Instant.now(), status.value(), status.getReasonPhrase(), message, path,
                span == null ? null : span.context().traceId());
    }

    public void write(HttpServletRequest req, HttpServletResponse res, HttpStatus status, String message) throws IOException {
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getWriter().write(json.writeValueAsString(build(status, message, req.getRequestURI())));
    }
}
