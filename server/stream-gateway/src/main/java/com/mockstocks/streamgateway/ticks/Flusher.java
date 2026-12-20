package com.mockstocks.streamgateway.ticks;

import com.mockstocks.streamgateway.GatewayStats;
import com.mockstocks.streamgateway.StreamProperties;
import com.mockstocks.streamgateway.session.ClientSession;
import com.mockstocks.streamgateway.session.SessionRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.CloseStatus;

import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Every {@code flush-interval-ms}, flushes all sessions in parallel on a dedicated pool (one thread per core), separate
 * from the Kafka consumer thread, so slow clients never stall consumption (DESIGN.md §7).
 */
@Component
public class Flusher implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Flusher.class);

    private final SessionRegistry registry;
    private final StreamProperties.Stream config;
    private final GatewayStats stats;
    private final ForkJoinPool pool = new ForkJoinPool(Runtime.getRuntime().availableProcessors());
    private ScheduledExecutorService scheduler;
    private volatile boolean running;

    public Flusher(SessionRegistry registry, StreamProperties props, GatewayStats stats) {
        this.registry = registry;
        this.config = props.stream();
        this.stats = stats;
    }

    @Override
    public void start() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().name("ws-flusher").daemon().unstarted(r));
        scheduler.scheduleAtFixedRate(this::flushAll, config.flushIntervalMs(), config.flushIntervalMs(), TimeUnit.MILLISECONDS);
        running = true;
        log.info("Flusher started: interval={}ms slowConsumerFlushes={} threads={}",
                config.flushIntervalMs(), config.slowConsumerFlushes(), pool.getParallelism());
    }

    private void flushAll() {
        try {
            pool.submit(() -> registry.all().parallelStream().forEach(this::flush)).join();
        } catch (RuntimeException e) {
            log.error("Flush cycle failed", e);
        }
    }

    private void flush(ClientSession s) {
        switch (s.flush(config.slowConsumerFlushes(), batch -> {
            stats.framesSent.increment();
            stats.ticksSent.increment(batch.size());
        })) {
            case SKIPPED -> stats.flushSkipped.increment();
            case SLOW -> {
                stats.slowDisconnects.increment();
                try (var a = MDC.putCloseable("userId", s.userId()); var b = MDC.putCloseable("sid", s.sid())) {
                    log.warn("Slow consumer: session={} still behind after {} flushes, closing with 1013",
                            s.id(), config.slowConsumerFlushes());
                }
                s.close(CloseStatus.SERVICE_OVERLOAD);
            }
            case IDLE, SENT -> {
                // nothing to do
            }
        }
    }

    @Override
    public void stop() {
        running = false;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        pool.shutdownNow();
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
