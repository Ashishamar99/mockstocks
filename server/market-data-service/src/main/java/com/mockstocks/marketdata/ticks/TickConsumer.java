package com.mockstocks.marketdata.ticks;

import com.mockstocks.common.logging.ThrottledLogger;
import com.mockstocks.common.model.Tick;
import com.mockstocks.common.model.Topics;
import com.mockstocks.marketdata.MarketDataStats;
import com.mockstocks.marketdata.prices.RedisPriceStore;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Consumes {@code ticks} in batches (shared group {@code market-data}, so partitions are spread across instances).
 * Per batch: keep only the newest tick per symbol and write those to Redis, then queue every tick for Postgres.
 * Trace IDs come from the payload (batch listeners have no per-record observation), see DESIGN.md §9.3.
 */
@Component
public class TickConsumer {

    private static final Logger log = LoggerFactory.getLogger(TickConsumer.class);

    private final JsonMapper json;
    private final RedisPriceStore redis;
    private final TickHistoryWriter history;
    private final MarketDataStats stats;
    private final ThrottledLogger throttled = new ThrottledLogger(log, 10_000);

    public TickConsumer(JsonMapper json, RedisPriceStore redis, TickHistoryWriter history, MarketDataStats stats) {
        this.json = json;
        this.redis = redis;
        this.history = history;
        this.stats = stats;
    }

    @KafkaListener(topics = Topics.TICKS, batch = "true")
    public void onBatch(List<ConsumerRecord<String, String>> records) {
        List<Tick> ticks = new ArrayList<>(records.size());
        Map<String, Tick> latest = new HashMap<>();
        for (ConsumerRecord<String, String> r : records) {
            try {
                Tick t = json.readValue(r.value(), Tick.class);
                ticks.add(t);
                latest.merge(t.symbol(), t, (a, b) -> b.seq() > a.seq() ? b : a);
                if (t.sampled()) {
                    try (var ignored = MDC.putCloseable("traceId", t.traceId())) {
                        log.info("Sampled tick consumed symbol={} seq={} partition={} offset={} kafkaLagMs={}",
                                t.symbol(), t.seq(), r.partition(), r.offset(), System.currentTimeMillis() - t.ingestTs());
                    }
                }
            } catch (RuntimeException e) {
                stats.badRecords.increment();
                throttled.warn("bad", "Skipping unreadable record partition={} offset={}: {}",
                        r.partition(), r.offset(), e.toString());
            }
        }
        stats.consumed.increment(ticks.size());

        try {
            stats.redisUpdated.increment(redis.updateLatest(latest.values()));
        } catch (RuntimeException e) {
            // Redis is only the snapshot cache: keep consuming and keep writing history
            stats.redisErrors.increment();
            throttled.error("redis", "Redis update failed for {} symbols: {}", latest.size(), e.toString());
        }
        history.enqueue(ticks);
    }
}
