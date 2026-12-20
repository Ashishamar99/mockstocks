package com.mockstocks.ingest;

import com.mockstocks.common.model.ExchangeTick;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Duration;

/**
 * The "streamer": a WebSocket client to the exchange feed. Every tick is handed to {@link TickProcessor} on one
 * dedicated thread, which keeps per-symbol order and keeps blocking work (Kafka metadata waits) off Netty's
 * event loop. Reconnects forever with exponential backoff (0.5 s to 10 s, with jitter).
 */
@Component
public class ExchangeFeedClient implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ExchangeFeedClient.class);

    private final IngestProperties props;
    private final TickProcessor processor;
    private final SequenceGuard sequenceGuard;
    private final IngestStats stats;
    private final JsonMapper json;
    private final ReactorNettyWebSocketClient client = new ReactorNettyWebSocketClient();
    private Scheduler pipeline;
    private Disposable connection;
    private volatile boolean running;

    public ExchangeFeedClient(IngestProperties props, TickProcessor processor, SequenceGuard sequenceGuard,
                              IngestStats stats, JsonMapper json) {
        this.props = props;
        this.processor = processor;
        this.sequenceGuard = sequenceGuard;
        this.stats = stats;
        this.json = json;
    }

    @Override
    public void start() {
        running = true;
        pipeline = Schedulers.newSingle("ingest-pipeline");
        URI uri = URI.create(props.exchangeFeedUrl());
        log.info("Connecting to exchange feed {} (tickSampleEvery={})", uri, props.tickSampleEvery());

        connection = Mono.defer(() -> client.execute(uri, session -> {
                    log.info("Connected to exchange feed {} session={}", uri, session.getId());
                    sequenceGuard.newFeedSession();
                    return session.receive()
                            .map(WebSocketMessage::getPayloadAsText)
                            .publishOn(pipeline, 4096)
                            .doOnNext(this::handle)
                            .then();
                }))
                // a clean close from the exchange is also a reason to reconnect
                .then(Mono.<Void>error(new IllegalStateException("feed closed by exchange")))
                .retryWhen(Retry.backoff(Long.MAX_VALUE, Duration.ofMillis(500))
                        .maxBackoff(Duration.ofSeconds(10))
                        .jitter(0.5)
                        .filter(e -> running)
                        .doBeforeRetry(signal -> {
                            stats.reconnects.increment();
                            log.warn("Exchange feed lost ({}); reconnect attempt {} to {}",
                                    signal.failure().toString(), signal.totalRetriesInARow() + 1, uri);
                        }))
                .subscribe(null, e -> log.error("Exchange feed client stopped", e));
    }

    private void handle(String frame) {
        try {
            processor.process(json.readValue(frame, ExchangeTick.class));
        } catch (RuntimeException e) {
            stats.invalid.increment();
            log.warn("Could not process feed frame: {} ({})", abbreviate(frame), e.toString());
        }
    }

    @Override
    public void stop() {
        running = false;
        if (connection != null) {
            connection.dispose();
        }
        if (pipeline != null) {
            pipeline.dispose();
        }
        log.info("Disconnected from exchange feed");
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private static String abbreviate(String s) {
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
