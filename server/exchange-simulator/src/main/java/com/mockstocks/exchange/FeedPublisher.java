package com.mockstocks.exchange;

import com.mockstocks.common.model.ExchangeTick;
import com.mockstocks.common.symbols.SymbolCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Generates ticks at {@code exchange.ticks-per-second} on one thread, every 10 ms, and multicasts them to
 * every connected feed client. A slow client only loses its own ticks (see {@link FeedWebSocketHandler}).
 */
@Component
public class FeedPublisher implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(FeedPublisher.class);
    private static final int EMIT_INTERVAL_MS = 10;
    private static final int STATS_INTERVAL_S = 10;

    private final ExchangeProperties props;
    private final TickGenerator generator;
    private final Sinks.Many<ExchangeTick> sink = Sinks.many().multicast().directBestEffort();
    private final LongAdder emitted = new LongAdder();
    private final AtomicInteger clients = new AtomicInteger();
    private ScheduledExecutorService scheduler;
    private double carry;
    private volatile boolean running;

    public FeedPublisher(ExchangeProperties props) {
        this.props = props;
        SymbolCatalog catalog = SymbolCatalog.load();
        this.generator = new TickGenerator(catalog.all(), props.volatility(), props.skew(), props.seed(),
                System.currentTimeMillis());
    }

    public Flux<ExchangeTick> ticks() {
        return sink.asFlux();
    }

    AtomicInteger clients() {
        return clients;
    }

    @Override
    public void start() {
        scheduler = Executors.newScheduledThreadPool(1, r -> Thread.ofPlatform().name("tick-emitter").daemon().unstarted(r));
        scheduler.scheduleAtFixedRate(this::emitBatch, EMIT_INTERVAL_MS, EMIT_INTERVAL_MS, TimeUnit.MILLISECONDS);
        scheduler.scheduleAtFixedRate(this::logStats, STATS_INTERVAL_S, STATS_INTERVAL_S, TimeUnit.SECONDS);
        running = true;
        log.info("Exchange started: symbols={} ticksPerSecond={} volatility={} skew={} seed={} feedPath={}",
                generator.symbolCount(), props.ticksPerSecond(), props.volatility(), props.skew(), props.seed(),
                props.feedPath());
    }

    @Override
    public void stop() {
        running = false;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        sink.tryEmitComplete();
        log.info("Exchange stopped after {} ticks", emitted.sum());
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void emitBatch() {
        try {
            // ticksPerSecond / 100 per 10 ms; the fractional part carries over so the rate is exact over time
            carry += props.ticksPerSecond() * EMIT_INTERVAL_MS / 1000.0;
            int count = (int) carry;
            carry -= count;
            for (int i = 0; i < count; i++) {
                ExchangeTick tick = generator.next();
                emitted.increment();
                if (clients.get() > 0) {
                    sink.tryEmitNext(tick);
                }
            }
        } catch (RuntimeException e) {
            log.error("Tick emission failed", e);
        }
    }

    private long lastEmitted;

    private void logStats() {
        long total = emitted.sum();
        log.info("stats: emitted={} ({}/s) feedClients={}", total, (total - lastEmitted) / STATS_INTERVAL_S, clients.get());
        lastEmitted = total;
    }
}
