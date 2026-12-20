package com.mockstocks.streamgateway;

import com.mockstocks.streamgateway.session.SessionRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Counters (also at /actuator/metrics) and a stats line every 10 s. */
@Component
public class GatewayStats {

    private static final Logger log = LoggerFactory.getLogger(GatewayStats.class);

    public final Counter ticksIn;
    public final Counter droppedNoSubs;
    public final Counter deliveries;
    public final Counter merged;
    public final Counter framesSent;
    public final Counter ticksSent;
    public final Counter flushSkipped;
    public final Counter slowDisconnects;
    public final Counter snapshots;

    private final SessionRegistry registry;
    private final StreamProperties props;
    private long lastTicksIn;
    private long lastTicksSent;
    private long lastFrames;

    public GatewayStats(MeterRegistry meters, SessionRegistry registry, StreamProperties props) {
        this.registry = registry;
        this.props = props;
        ticksIn = meters.counter("stream.ticks.in");
        droppedNoSubs = meters.counter("stream.ticks.dropped.nosubs");
        deliveries = meters.counter("stream.ticks.deliveries");
        merged = meters.counter("stream.ticks.merged");
        framesSent = meters.counter("stream.frames.sent");
        ticksSent = meters.counter("stream.ticks.sent");
        flushSkipped = meters.counter("stream.flush.skipped");
        slowDisconnects = meters.counter("stream.sessions.slow_disconnects");
        snapshots = meters.counter("stream.snapshots");
        meters.gauge("stream.sessions", registry, SessionRegistry::sessionCount);
        meters.gauge("stream.subscriptions", registry, SessionRegistry::subscriptionCount);
    }

    @Scheduled(fixedRate = 10_000, initialDelay = 10_000)
    void logStats() {
        long in = (long) ticksIn.count();
        long sent = (long) ticksSent.count();
        long frames = (long) framesSent.count();
        log.info("stats[{}]: sessions={} subscriptions={} ticksIn={}/s droppedNoSubs={} deliveries={} merged={} "
                        + "ticksSent={}/s frames={}/s flushSkipped={} slowDisconnects={} snapshots={}",
                props.stream().instanceId(), registry.sessionCount(), registry.subscriptionCount(),
                (in - lastTicksIn) / 10, (long) droppedNoSubs.count(), (long) deliveries.count(), (long) merged.count(),
                (sent - lastTicksSent) / 10, (frames - lastFrames) / 10, (long) flushSkipped.count(),
                (long) slowDisconnects.count(), (long) snapshots.count());
        lastTicksIn = in;
        lastTicksSent = sent;
        lastFrames = frames;
    }
}
