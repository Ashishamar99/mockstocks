package com.mockstocks.apigateway.web;

import com.mockstocks.common.tracing.TraceKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.regex.Pattern;

/**
 * First filter for every request:
 * <ul>
 *   <li>returns the trace ID to the browser in {@code X-Trace-Id} (also on errors the gateway produces itself);</li>
 *   <li>refuses {@code /internal/**}, which is for service-to-service calls only;</li>
 *   <li>writes one access-log line per request, with the {@code token} query parameter redacted.</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class EdgeFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger("access");
    private static final Pattern TOKEN = Pattern.compile("(?i)([?&]token=)[^&]*");

    private final Traces traces;
    private final ErrorResponses errors;

    public EdgeFilter(Traces traces, ErrorResponses errors) {
        this.traces = traces;
        this.errors = errors;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        long start = System.nanoTime();
        String traceId = traces.traceId(exchange);
        if (traceId != null) {
            exchange.getResponse().beforeCommit(() -> {
                exchange.getResponse().getHeaders().set(TraceKeys.HEADER_TRACE_ID, traceId);
                return Mono.empty();
            });
        }

        Mono<Void> result = exchange.getRequest().getPath().value().startsWith("/internal/")
                ? errors.write(exchange, HttpStatus.NOT_FOUND, "Not found")
                : chain.filter(exchange);

        return result.doFinally(signal -> logAccess(exchange, traceId, start));
    }

    private static void logAccess(ServerWebExchange exchange, String traceId, long start) {
        ServerHttpRequest req = exchange.getRequest();
        HttpStatusCode status = exchange.getResponse().getStatusCode();
        String userId = exchange.getAttribute(JwtAuthFilter.USER_ID_ATTRIBUTE);
        putIfPresent(TraceKeys.MDC_TRACE_ID, traceId);
        putIfPresent(TraceKeys.MDC_USER_ID, userId);
        putIfPresent(TraceKeys.MDC_SESSION_ID, req.getHeaders().getFirst(TraceKeys.HEADER_SESSION_ID));
        try {
            log.info("{} {} -> {} {}ms", req.getMethod(), redact(req.getURI().getRawPath(), req.getURI().getRawQuery()),
                    status == null ? "-" : status.value(), (System.nanoTime() - start) / 1_000_000);
        } finally {
            MDC.remove(TraceKeys.MDC_TRACE_ID);
            MDC.remove(TraceKeys.MDC_USER_ID);
            MDC.remove(TraceKeys.MDC_SESSION_ID);
        }
    }

    private static void putIfPresent(String key, String value) {
        if (value != null) {
            MDC.put(key, value);
        }
    }

    static String redact(String path, String query) {
        if (query == null) {
            return path;
        }
        return TOKEN.matcher("?" + query).replaceAll("$1***").replaceFirst("^\\?", path + "?");
    }
}
