package com.mockstocks.marketdata.prices;

import com.mockstocks.common.logging.ThrottledLogger;
import com.mockstocks.common.model.PriceSnapshot;
import com.mockstocks.common.model.PriceSource;
import com.mockstocks.marketdata.ticks.TickHistoryWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Latest price lookup: Redis first ({@code src=CACHE}), then Postgres for whatever Redis didn't have
 * ({@code src=DB}). Symbols with no price anywhere are left out. Results keep the requested order.
 */
@Service
public class PriceService {

    private static final Logger log = LoggerFactory.getLogger(PriceService.class);

    private final RedisPriceStore redis;
    private final TickHistoryWriter history;
    private final ThrottledLogger throttled = new ThrottledLogger(log, 10_000);

    public PriceService(RedisPriceStore redis, TickHistoryWriter history) {
        this.redis = redis;
        this.history = history;
    }

    public List<PriceSnapshot> latest(List<String> symbols) {
        Map<String, PriceSnapshot> found = new HashMap<>();
        try {
            found.putAll(redis.get(symbols));
        } catch (RuntimeException e) {
            throttled.warn("redis", "Redis price lookup failed, falling back to Postgres: {}", e.toString());
        }
        List<String> missing = symbols.stream().filter(s -> !found.containsKey(s)).toList();
        if (!missing.isEmpty()) {
            found.putAll(history.latest(missing));
        }

        List<PriceSnapshot> out = new ArrayList<>(found.size());
        Map<PriceSource, Integer> bySource = new EnumMap<>(PriceSource.class);
        for (String s : symbols) {
            PriceSnapshot p = found.get(s);
            if (p != null) {
                out.add(p);
                bySource.merge(p.src(), 1, Integer::sum);
            }
        }
        log.info("Price lookup requested={} cache={} db={} notFound={}", symbols.size(),
                bySource.getOrDefault(PriceSource.CACHE, 0), bySource.getOrDefault(PriceSource.DB, 0),
                symbols.size() - out.size());
        return out;
    }
}
