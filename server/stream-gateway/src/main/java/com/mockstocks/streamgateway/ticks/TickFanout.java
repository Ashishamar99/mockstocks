package com.mockstocks.streamgateway.ticks;

import com.mockstocks.common.logging.ThrottledLogger;
import com.mockstocks.common.model.Tick;
import com.mockstocks.common.model.Topics;
import com.mockstocks.streamgateway.GatewayStats;
import com.mockstocks.streamgateway.session.ClientSession;
import com.mockstocks.streamgateway.session.SessionRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;

/**
 * Reads every tick (this instance has its own consumer group) and hands it to the sessions subscribed to its symbol.
 * A tick with no subscribers on this instance is dropped here. Sending happens later, in the flusher.
 */
@Component
public class TickFanout {

    private static final Logger log = LoggerFactory.getLogger(TickFanout.class);

    private final JsonMapper json;
    private final SessionRegistry registry;
    private final LastPriceCache cache;
    private final GatewayStats stats;
    private final ThrottledLogger throttled = new ThrottledLogger(log, 10_000);

    public TickFanout(JsonMapper json, SessionRegistry registry, LastPriceCache cache, GatewayStats stats) {
        this.json = json;
        this.registry = registry;
        this.cache = cache;
        this.stats = stats;
    }

    @KafkaListener(id = "ticks", idIsGroup = false, topics = Topics.TICKS, batch = "true")
    public void onBatch(List<ConsumerRecord<String, String>> records) {
        for (ConsumerRecord<String, String> r : records) {
            Tick tick;
            try {
                tick = json.readValue(r.value(), Tick.class);
            } catch (RuntimeException e) {
                throttled.warn("bad", "Skipping unreadable tick partition={} offset={}: {}", r.partition(), r.offset(), e.toString());
                continue;
            }
            stats.ticksIn.increment();
            cache.update(tick);

            Set<ClientSession> subscribers = registry.subscribers(tick.symbol());
            int delivered = 0;
            int merged = 0;
            for (ClientSession s : subscribers) {
                delivered++;
                if (s.offer(tick)) {
                    merged++;
                }
            }
            if (delivered == 0) {
                stats.droppedNoSubs.increment();
            } else {
                stats.deliveries.increment(delivered);
                stats.merged.increment(merged);
            }
            if (tick.sampled()) {
                try (var ignored = MDC.putCloseable("traceId", tick.traceId())) {
                    log.info("Sampled tick symbol={} seq={} subscribers={}{} kafkaLagMs={}", tick.symbol(), tick.seq(),
                            delivered, delivered == 0 ? " (dropped: no subscribers)" : "",
                            System.currentTimeMillis() - tick.ingestTs());
                }
            }
        }
    }
}
