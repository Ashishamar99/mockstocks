package com.mockstocks.user.watchlist;

import com.mockstocks.common.model.Topics;
import com.mockstocks.common.model.WatchlistEvent;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

/**
 * Publishes {@code watchlist-events} (key = userId) after the DB transaction commits, so a rolled-back change is
 * never announced. Runs on the request thread, so the request's trace continues into Kafka (traceparent header)
 * and the trace ID is also put in the payload. If the send fails the change stands and only the "refresh" hint to
 * other tabs is lost (acceptable for the POC; production would use a transactional outbox).
 */
@Component
public class WatchlistEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(WatchlistEventPublisher.class);

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final Tracer tracer;

    public WatchlistEventPublisher(KafkaTemplate<String, String> kafka, JsonMapper json, Tracer tracer) {
        this.kafka = kafka;
        this.json = json;
        this.tracer = tracer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onWatchlistChanged(WatchlistChanged change) {
        Span span = tracer.currentSpan();
        WatchlistEvent event = new WatchlistEvent(UUID.randomUUID().toString(), change.userId().toString(),
                change.symbol(), change.action(), change.originSessionId(), System.currentTimeMillis(),
                span == null ? null : span.context().traceId());
        try {
            kafka.send(Topics.WATCHLIST_EVENTS, event.userId(), json.writeValueAsString(event))
                    .whenComplete((result, error) -> {
                        if (error != null) {
                            log.error("Failed to publish watchlist event eventId={} symbol={} action={}: {}",
                                    event.eventId(), event.symbol(), event.action(), error.toString());
                        } else {
                            // runs on Kafka's callback thread: userId isn't in the MDC here, so it goes in the message
                            log.info("Published watchlist event eventId={} userId={} symbol={} action={} partition={} offset={}",
                                    event.eventId(), event.userId(), event.symbol(), event.action(),
                                    result.getRecordMetadata().partition(), result.getRecordMetadata().offset());
                        }
                    });
        } catch (RuntimeException e) {
            log.error("Failed to publish watchlist event eventId={} symbol={} action={}: {}",
                    event.eventId(), event.symbol(), event.action(), e.toString());
        }
    }
}
