package com.mockstocks.ingest;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** Counters (also exposed at /actuator/metrics) and a stats line every 10 s. */
@Component
public class IngestStats {

    private static final Logger log = LoggerFactory.getLogger(IngestStats.class);

    final Counter received;
    final Counter published;
    final Counter invalid;
    final Counter stale;
    final Counter tooOld;
    final Counter gaps;
    final Counter sendErrors;
    final Counter reconnects;

    private final LongAdder lagSumMs = new LongAdder();
    private final LongAdder lagCount = new LongAdder();
    private final AtomicLong lagMaxMs = new AtomicLong();
    private long lastReceived;

    public IngestStats(MeterRegistry registry) {
        received = registry.counter("ingest.ticks", "outcome", "received");
        published = registry.counter("ingest.ticks", "outcome", "published");
        invalid = registry.counter("ingest.ticks", "outcome", "invalid");
        stale = registry.counter("ingest.ticks", "outcome", "stale");
        tooOld = registry.counter("ingest.ticks", "outcome", "too_old");
        gaps = registry.counter("ingest.ticks", "outcome", "gap");
        sendErrors = registry.counter("ingest.ticks", "outcome", "send_error");
        reconnects = registry.counter("ingest.feed.reconnects");
    }

    void recordLag(long lagMs) {
        lagSumMs.add(lagMs);
        lagCount.increment();
        lagMaxMs.accumulateAndGet(lagMs, Math::max);
    }

    @Scheduled(fixedRate = 10_000, initialDelay = 10_000)
    void logStats() {
        long recv = (long) received.count();
        long n = lagCount.sumThenReset();
        long sum = lagSumMs.sumThenReset();
        long max = lagMaxMs.getAndSet(0);
        log.info("stats: received={} ({}/s) published={} invalid={} stale={} tooOld={} gaps={} sendErrors={} reconnects={} feedLagMs(avg={}, max={})",
                recv, (recv - lastReceived) / 10, (long) published.count(), (long) invalid.count(), (long) stale.count(),
                (long) tooOld.count(),
                (long) gaps.count(), (long) sendErrors.count(), (long) reconnects.count(), n == 0 ? 0 : sum / n, max);
        lastReceived = recv;
    }
}
