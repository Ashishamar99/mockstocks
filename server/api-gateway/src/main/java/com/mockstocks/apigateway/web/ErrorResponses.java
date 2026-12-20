package com.mockstocks.apigateway.web;

import com.mockstocks.common.model.ApiError;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;

/** Writes the same ApiError body (with trace ID) the services use, for errors the gateway itself returns. */
@Component
public class ErrorResponses {

    private final JsonMapper json;
    private final Traces traces;

    public ErrorResponses(JsonMapper json, Traces traces) {
        this.json = json;
        this.traces = traces;
    }

    public Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String message) {
        ServerHttpResponse res = exchange.getResponse();
        res.setStatusCode(status);
        res.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        ApiError body = new ApiError(Instant.now(), status.value(), status.getReasonPhrase(), message,
                exchange.getRequest().getPath().value(), traces.traceId(exchange));
        DataBuffer buffer = res.bufferFactory().wrap(json.writeValueAsBytes(body));
        return res.writeWith(Mono.just(buffer));
    }
}
