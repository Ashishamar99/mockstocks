package com.mockstocks.marketdata;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

/** Counters (also at /actuator/metrics) and a stats line every 10 s. */
@Component
public class MarketDataStats {

    private static final Logger log = LoggerFactory.getLogger(MarketDataStats.class);

    public final Counter consumed;
    public final Counter badRecords;
    public final Counter redisUpdated;
    public final Counter redisErrors;
    public final Counter dbWritten;
    public final Counter dbErrors;
    public final Counter dbDropped;

    private final AtomicInteger dbQueue = new AtomicInteger();
    private IntSupplier dbQueueSize = () -> 0;
    private long lastConsumed;

    public MarketDataStats(MeterRegistry registry) {
        consumed = registry.counter("marketdata.ticks.consumed");
        badRecords = registry.counter("marketdata.ticks.bad");
        redisUpdated = registry.counter("marketdata.redis.updated");
        redisErrors = registry.counter("marketdata.redis.errors");
        dbWritten = registry.counter("marketdata.db.written");
        dbErrors = registry.counter("marketdata.db.errors");
        dbDropped = registry.counter("marketdata.db.dropped");
        registry.gauge("marketdata.db.queue", dbQueue, AtomicInteger::get);
    }

    public void bindDbQueue(IntSupplier size) {
        this.dbQueueSize = size;
    }

    @Scheduled(fixedRate = 10_000, initialDelay = 10_000)
    void logStats() {
        long c = (long) consumed.count();
        dbQueue.set(dbQueueSize.getAsInt());
        log.info("stats: consumed={} ({}/s) bad={} redisUpdated={} redisErrors={} dbWritten={} dbQueue={} dbErrors={} dbDropped={}",
                c, (c - lastConsumed) / 10, (long) badRecords.count(), (long) redisUpdated.count(),
                (long) redisErrors.count(), (long) dbWritten.count(), dbQueue.get(), (long) dbErrors.count(),
                (long) dbDropped.count());
        lastConsumed = c;
    }
}
