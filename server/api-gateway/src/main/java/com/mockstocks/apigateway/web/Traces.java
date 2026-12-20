package com.mockstocks.apigateway.web;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.TracingObservationHandler;
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * The trace ID of the current request. The HTTP server observation (started before any filter) stores its span in
 * the exchange, so this works synchronously in any filter without relying on thread-locals.
 */
@Component
public class Traces {

    private final Tracer tracer;

    public Traces(Tracer tracer) {
        this.tracer = tracer;
    }

    public String traceId(ServerWebExchange exchange) {
        return ServerRequestObservationContext.findCurrent(exchange.getAttributes())
                .map(c -> (TracingObservationHandler.TracingContext) c.get(TracingObservationHandler.TracingContext.class))
                .map(tc -> tc.getSpan())
                .map(span -> span.context().traceId())
                .orElseGet(() -> {
                    Span current = tracer.currentSpan();
                    return current == null ? null : current.context().traceId();
                });
    }
}
