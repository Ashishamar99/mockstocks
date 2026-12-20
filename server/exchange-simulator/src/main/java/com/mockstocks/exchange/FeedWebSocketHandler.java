package com.mockstocks.exchange;

import com.mockstocks.common.model.ExchangeTick;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.BufferOverflowStrategy;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Serves the exchange feed: one JSON {@link ExchangeTick} per WebSocket text frame.
 * Each connection buffers up to {@link #BUFFER} ticks; beyond that its ticks are dropped and counted,
 * so one slow client cannot slow down the generator or other clients.
 */
@Component
public class FeedWebSocketHandler implements WebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(FeedWebSocketHandler.class);
    private static final int BUFFER = 10_000;

    private final FeedPublisher publisher;
    private final JsonMapper json;

    public FeedWebSocketHandler(FeedPublisher publisher, JsonMapper json) {
        this.publisher = publisher;
        this.json = json;
    }

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String remote = String.valueOf(session.getHandshakeInfo().getRemoteAddress());
        long startedAt = System.nanoTime();
        AtomicLong sent = new AtomicLong();
        AtomicLong dropped = new AtomicLong();
        int nowConnected = publisher.clients().incrementAndGet();
        log.info("Feed client connected: session={} remote={} clients={}", session.getId(), remote, nowConnected);

        var frames = publisher.ticks()
                .onBackpressureBuffer(BUFFER, t -> dropped.incrementAndGet(), BufferOverflowStrategy.DROP_OLDEST)
                .map(tick -> {
                    sent.incrementAndGet();
                    return session.textMessage(json.writeValueAsString(tick));
                });

        // Inbound frames are ignored, but reading them lets us notice when the client goes away.
        Mono<Void> inbound = session.receive().then();

        return Mono.firstWithSignal(session.send(frames), inbound)
                .doFinally(signal -> {
                    int left = publisher.clients().decrementAndGet();
                    log.info("Feed client disconnected: session={} remote={} signal={} sent={} dropped={} duration={}s clients={}",
                            session.getId(), remote, signal, sent.get(), dropped.get(),
                            Duration.ofNanos(System.nanoTime() - startedAt).toSeconds(), left);
                });
    }
}
