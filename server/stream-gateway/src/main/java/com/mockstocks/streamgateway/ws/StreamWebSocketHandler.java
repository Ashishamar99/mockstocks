package com.mockstocks.streamgateway.ws;

import com.mockstocks.common.security.JwtClaims;
import com.mockstocks.common.security.JwtTokens;
import com.mockstocks.common.symbols.SymbolCatalog;
import com.mockstocks.common.tracing.TraceKeys;
import com.mockstocks.common.ws.ClientMessage;
import com.mockstocks.common.ws.ServerMessages;
import com.mockstocks.streamgateway.GatewayStats;
import com.mockstocks.streamgateway.StreamProperties;
import com.mockstocks.streamgateway.session.ClientSession;
import com.mockstocks.streamgateway.session.SessionRegistry;
import com.mockstocks.streamgateway.snapshot.SnapshotService;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.socket.CloseStatus;
import org.springframework.web.reactive.socket.HandshakeInfo;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

/**
 * {@code /ws/stream?token=<jwt>&sid=<tab session id>}: the client WebSocket (DESIGN.md §6).
 *
 * <p>Tracing: the connection continues the trace of the handshake request (the api-gateway's traceparent), and each
 * client message gets its own span in that trace, so a whole connection can be found with one trace ID.
 */
@Component
public class StreamWebSocketHandler implements WebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(StreamWebSocketHandler.class);
    private static final CloseStatus IDLE = new CloseStatus(1000, "idle timeout");
    private static final CloseStatus TOKEN_EXPIRED = new CloseStatus(1008, "token expired");
    private static final CloseStatus UNAUTHORIZED = new CloseStatus(1008, "unauthorized");
    private static final CloseStatus SHUTTING_DOWN = new CloseStatus(1001, "server shutting down");

    private final JwtTokens jwt;
    private final SymbolCatalog catalog;
    private final SessionRegistry registry;
    private final SnapshotService snapshots;
    private final GatewayStats stats;
    private final JsonMapper json;
    private final Tracer tracer;
    private final Propagator propagator;
    private final StreamProperties.Stream config;

    public StreamWebSocketHandler(JwtTokens jwt, SymbolCatalog catalog, SessionRegistry registry,
                                  SnapshotService snapshots, GatewayStats stats, JsonMapper json, Tracer tracer,
                                  Propagator propagator, StreamProperties props) {
        this.jwt = jwt;
        this.catalog = catalog;
        this.registry = registry;
        this.snapshots = snapshots;
        this.stats = stats;
        this.json = json;
        this.tracer = tracer;
        this.propagator = propagator;
        this.config = props.stream();
    }

    @Override
    public Mono<Void> handle(WebSocketSession ws) {
        HandshakeInfo hs = ws.getHandshakeInfo();
        if (!registry.isAccepting()) {
            // shutting down: the load balancer may still route here until its next health check
            log.info("WS refused during shutdown remote={}", hs.getRemoteAddress());
            return ws.close(SHUTTING_DOWN);
        }
        MultiValueMap<String, String> query = UriComponentsBuilder.fromUri(hs.getUri()).build().getQueryParams();
        String sid = decode(query.getFirst("sid"));
        Span connection = propagator.extract(hs.getHeaders(), HttpHeaders::getFirst)
                .name("ws.connection").start();
        connection.tag("instance", config.instanceId());

        Optional<JwtClaims> claims = jwt.verify(decode(query.getFirst("token")));
        if (claims.isEmpty()) {
            inScope(connection, null, sid, () -> log.info("WS rejected: missing, invalid or expired token remote={}",
                    hs.getRemoteAddress()));
            String error = json.writeValueAsString(ServerMessages.Error.of(null, ServerMessages.UNAUTHORIZED,
                    "Missing, invalid or expired token", connection.context().traceId()));
            connection.end();
            return ws.send(Mono.just(ws.textMessage(error))).then(ws.close(UNAUTHORIZED));
        }

        JwtClaims user = claims.get();
        ClientSession session = new ClientSession(UUID.randomUUID().toString(), user.userId(), sid, connection, json,
                status -> ws.close(status).subscribe());
        registry.register(session);
        inScope(connection, user.userId(), sid, () -> log.info("WS connected session={} instance={} remote={} sessionsOnInstance={}",
                session.id(), config.instanceId(), hs.getRemoteAddress(), registry.sessionCount()));

        // the token's expiry ends the connection; the client logs in again and reconnects
        Duration untilExpiry = Duration.between(Instant.now(), user.expiresAt());
        Disposable expiry = Mono.delay(untilExpiry.isNegative() ? Duration.ZERO : untilExpiry)
                .subscribe(x -> {
                    inScope(connection, user.userId(), sid, () -> log.info("WS closing session={}: token expired", session.id()));
                    session.close(TOKEN_EXPIRED);
                });

        Flux<WebSocketMessage> outbound = Flux.merge(
                session.outbound().map(ws::textMessage),
                Flux.interval(Duration.ofSeconds(config.pingIntervalSeconds()))
                        .map(i -> ws.pingMessage(factory -> factory.wrap(new byte[0]))));

        Mono<Void> inbound = ws.receive()
                .timeout(Duration.ofSeconds(config.idleTimeoutSeconds()))
                .filter(m -> m.getType() == WebSocketMessage.Type.TEXT)
                .map(WebSocketMessage::getPayloadAsText)
                .doOnNext(text -> onMessage(session, text))
                .then()
                .onErrorResume(TimeoutException.class, e -> {
                    inScope(connection, user.userId(), sid, () -> log.info("WS closing session={}: idle for {}s",
                            session.id(), config.idleTimeoutSeconds()));
                    session.close(IDLE);
                    return Mono.empty();
                });

        return Mono.firstWithSignal(inbound, ws.send(outbound))
                .doFinally(signal -> {
                    expiry.dispose();
                    int symbols = session.symbols().size();
                    registry.unregister(session);
                    inScope(connection, user.userId(), sid, () -> log.info(
                            "WS disconnected session={} signal={} symbols={} connectedFor={}s sessionsOnInstance={}",
                            session.id(), signal, symbols,
                            Duration.between(session.connectedAt(), Instant.now()).toSeconds(), registry.sessionCount()));
                    connection.end();
                });
    }

    // ---------------------------------------------------------------- client messages

    private void onMessage(ClientSession session, String text) {
        Span span = tracer.nextSpan(session.connectionSpan()).name("ws.message").start();
        try {
            inScope(span, session.userId(), session.sid(), () -> {
                ClientMessage msg;
                try {
                    msg = json.readValue(text, ClientMessage.class);
                } catch (RuntimeException e) {
                    reject(session, null, ServerMessages.BAD_REQUEST, "Malformed message", span);
                    return;
                }
                switch (msg.type() == null ? "" : msg.type()) {
                    case ClientMessage.SUBSCRIBE -> subscribe(session, msg, span);
                    case ClientMessage.UNSUBSCRIBE -> unsubscribe(session, msg, span);
                    case ClientMessage.PING -> session.emit(ServerMessages.Pong.INSTANCE);
                    default -> reject(session, msg.reqId(), ServerMessages.BAD_REQUEST, "Unknown message type: " + msg.type(), span);
                }
            });
        } finally {
            span.end();
        }
    }

    private void subscribe(ClientSession session, ClientMessage msg, Span span) {
        List<String> requested = normalize(msg.symbols());
        if (requested.isEmpty()) {
            reject(session, msg.reqId(), ServerMessages.BAD_REQUEST, "symbols must not be empty", span);
            return;
        }
        List<String> unknown = requested.stream().filter(s -> !catalog.contains(s)).toList();
        if (!unknown.isEmpty()) {
            reject(session, msg.reqId(), ServerMessages.UNKNOWN_SYMBOL, "Unknown symbols: " + String.join(",", unknown), span);
            return;
        }
        long newCount = requested.stream().filter(s -> !session.symbols().contains(s)).count();
        if (session.symbols().size() + newCount > config.maxSubscriptions()) {
            reject(session, msg.reqId(), ServerMessages.SUB_LIMIT,
                    "Max " + config.maxSubscriptions() + " symbols per connection", span);
            return;
        }

        List<String> added = registry.subscribe(session, requested);
        String traceId = span.context().traceId();
        session.emit(ServerMessages.Subscribed.of(msg.reqId(), requested, traceId));
        log.info("Subscribed reqId={} requested={} new={} total={}", msg.reqId(), requested.size(), added.size(),
                session.symbols().size());
        if (added.isEmpty()) {
            return;
        }
        snapshots.snapshot(added).subscribe(
                result -> inScope(span, session.userId(), session.sid(), () -> {
                    int sent = session.sendSnapshot(result.ticks());
                    stats.snapshots.increment(sent);
                    log.info("Snapshot reqId={} sent={} sources[{}] notFound={}", msg.reqId(), sent,
                            SnapshotService.describe(result.bySource()), result.notFound());
                }),
                error -> inScope(span, session.userId(), session.sid(),
                        () -> log.warn("Snapshot failed reqId={}: {}", msg.reqId(), error.toString())));
    }

    private void unsubscribe(ClientSession session, ClientMessage msg, Span span) {
        List<String> requested = normalize(msg.symbols());
        List<String> removed = registry.unsubscribe(session, requested);
        session.emit(ServerMessages.Unsubscribed.of(msg.reqId(), requested, span.context().traceId()));
        log.info("Unsubscribed reqId={} requested={} removed={} total={}", msg.reqId(), requested.size(), removed.size(),
                session.symbols().size());
    }

    private void reject(ClientSession session, String reqId, String code, String message, Span span) {
        log.info("Rejected reqId={} code={}: {}", reqId, code, message);
        session.emit(ServerMessages.Error.of(reqId, code, message, span.context().traceId()));
    }

    // ---------------------------------------------------------------- helpers

    /** Runs with the span's trace/span IDs and the user/tab IDs in the MDC, whatever thread we're on. */
    private void inScope(Span span, String userId, String sid, Runnable action) {
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            if (userId != null) {
                MDC.put(TraceKeys.MDC_USER_ID, userId);
            }
            if (sid != null) {
                MDC.put(TraceKeys.MDC_SESSION_ID, sid);
            }
            action.run();
        } finally {
            MDC.remove(TraceKeys.MDC_USER_ID);
            MDC.remove(TraceKeys.MDC_SESSION_ID);
        }
    }

    private static List<String> normalize(List<String> symbols) {
        if (symbols == null) {
            return List.of();
        }
        return symbols.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .distinct()
                .toList();
    }

    private static String decode(String value) {
        return value == null ? null : URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
