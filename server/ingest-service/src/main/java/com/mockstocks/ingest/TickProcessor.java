package com.mockstocks.ingest;

import com.mockstocks.common.logging.ThrottledLogger;
import com.mockstocks.common.model.ExchangeTick;
import com.mockstocks.common.model.Tick;
import com.mockstocks.common.model.Topics;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

/**
 * Validates, orders and publishes one exchange tick. Each tick starts a new trace; its trace ID travels in the
 * Kafka payload so downstream services can log under the same ID (DESIGN.md §9.3).
 * Runs on the single ingest pipeline thread.
 */
@Component
public class TickProcessor {

    private static final Logger log = LoggerFactory.getLogger(TickProcessor.class);

    private final TickValidator validator;
    private final SequenceGuard sequenceGuard;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final Tracer tracer;
    private final IngestStats stats;
    private final int sampleEvery;
    private final long maxTickAgeMs;
    private final ThrottledLogger throttled = new ThrottledLogger(log, 10_000);
    private long count;

    public TickProcessor(TickValidator validator, SequenceGuard sequenceGuard, KafkaTemplate<String, String> kafka,
                         JsonMapper json, Tracer tracer, IngestStats stats, IngestProperties props) {
        this.validator = validator;
        this.sequenceGuard = sequenceGuard;
        this.kafka = kafka;
        this.json = json;
        this.tracer = tracer;
        this.stats = stats;
        this.sampleEvery = Math.max(1, props.tickSampleEvery());
        this.maxTickAgeMs = props.maxTickAgeMs() > 0 ? props.maxTickAgeMs() : Long.MAX_VALUE;
    }

    public void process(ExchangeTick tick) {
        stats.received.increment();
        long ingestTs = System.currentTimeMillis();

        Optional<String> invalid = validator.validate(tick);
        if (invalid.isPresent()) {
            stats.invalid.increment();
            throttled.warn("invalid", "Dropped invalid tick ({}): {}", invalid.get(), tick);
            return;
        }

        long age = ingestTs - tick.exchangeTs();
        if (age > maxTickAgeMs) {
            // we fell behind (e.g. Kafka was down): an old price is useless to a real-time client
            stats.tooOld.increment();
            throttled.warn("too-old", "Dropped tick older than {} ms (age {} ms): pipeline is behind", maxTickAgeMs, age);
            return;
        }

        long previous = sequenceGuard.lastAccepted(tick.symbol());
        switch (sequenceGuard.check(tick.symbol(), tick.seq())) {
            case STALE -> {
                stats.stale.increment();
                log.debug("Dropped stale/duplicate tick symbol={} seq={} lastSeq={}", tick.symbol(), tick.seq(), previous);
                return;
            }
            case GAP -> {
                stats.gaps.increment();
                throttled.warn("gap", "Sequence gap symbol={} lastSeq={} seq={} missing={}",
                        tick.symbol(), previous, tick.seq(), tick.seq() - previous - 1);
            }
            case RESYNC -> log.debug("Resync after reconnect symbol={} lastSeq={} seq={}", tick.symbol(), previous, tick.seq());
            case IN_ORDER -> {
                // normal case
            }
        }
        stats.recordLag(ingestTs - tick.exchangeTs());

        boolean sampled = ++count % sampleEvery == 0;
        Span span = tracer.nextSpan().name("ingest.tick").start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span); var mdc = MDC.putCloseable("symbol", tick.symbol())) {
            String traceId = span.context().traceId();
            Tick out = new Tick(tick.symbol(), tick.price(), tick.exchangeTs(), tick.seq(), ingestTs, traceId, sampled);
            if (sampled) {
                log.info("Sampled tick received symbol={} seq={} price={} feedLagMs={}",
                        tick.symbol(), tick.seq(), tick.price(), ingestTs - tick.exchangeTs());
            } else {
                log.debug("Tick symbol={} seq={} price={}", tick.symbol(), tick.seq(), tick.price());
            }
            send(out);
        } finally {
            span.end();
        }
    }

    private void send(Tick tick) {
        String payload = json.writeValueAsString(tick);
        try {
            // key = symbol: all ticks of a symbol land in one partition, so their order is kept
            kafka.send(Topics.TICKS, tick.symbol(), payload).whenComplete((result, error) -> {
                if (error != null) {
                    stats.sendErrors.increment();
                    throttled.error("send", "Kafka send failed symbol={} seq={} traceId={}: {}",
                            tick.symbol(), tick.seq(), tick.traceId(), error.toString());
                } else {
                    stats.published.increment();
                    if (tick.sampled()) {
                        log.info("Sampled tick published symbol={} seq={} partition={} offset={} traceId={}",
                                tick.symbol(), tick.seq(), result.getRecordMetadata().partition(),
                                result.getRecordMetadata().offset(), tick.traceId());
                    }
                }
            });
        } catch (RuntimeException e) {
            // e.g. metadata not available within max.block.ms while Kafka is down
            stats.sendErrors.increment();
            throttled.error("send", "Kafka send failed symbol={} seq={} traceId={}: {}",
                    tick.symbol(), tick.seq(), tick.traceId(), e.toString());
        }
    }
}
