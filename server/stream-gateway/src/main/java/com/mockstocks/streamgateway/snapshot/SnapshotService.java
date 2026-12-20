package com.mockstocks.streamgateway.snapshot;

import com.mockstocks.common.logging.ThrottledLogger;
import com.mockstocks.common.model.PriceSnapshot;
import com.mockstocks.common.model.PriceSource;
import com.mockstocks.common.model.Tick;
import com.mockstocks.common.ws.WsTick;
import com.mockstocks.streamgateway.ticks.LastPriceCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Starting price for newly subscribed symbols (DESIGN.md §6.2):
 * 1. this instance's in-memory latest tick, 2. Redis, 3. market-data-service (Postgres). Each step only asks for what
 * the previous one missed. A failing step is logged and skipped, never fatal: the live tick fills the row anyway.
 */
@Service
public class SnapshotService {

    private static final Logger log = LoggerFactory.getLogger(SnapshotService.class);
    private static final Duration REDIS_TIMEOUT = Duration.ofMillis(500);
    private static final Duration MARKET_DATA_TIMEOUT = Duration.ofSeconds(2);

    public record Result(List<WsTick> ticks, Map<String, Integer> bySource, int notFound) {
    }

    private final LastPriceCache memory;
    private final ReactiveStringRedisTemplate redis;
    private final WebClient marketData;
    private final ThrottledLogger throttled = new ThrottledLogger(log, 10_000);

    public SnapshotService(LastPriceCache memory, ReactiveStringRedisTemplate redis, WebClient marketDataClient) {
        this.memory = memory;
        this.redis = redis;
        this.marketData = marketDataClient;
    }

    public Mono<Result> snapshot(List<String> symbols) {
        Map<String, WsTick> found = new LinkedHashMap<>();
        Map<String, Integer> bySource = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (String s : symbols) {
            Tick t = memory.get(s);
            if (t != null) {
                found.put(s, new WsTick(s, t.price(), t.exchangeTs(), t.seq(), PriceSource.CACHE));
            } else {
                missing.add(s);
            }
        }
        bySource.put("memory", found.size());

        return fromRedis(missing)
                .flatMap(redisHits -> {
                    found.putAll(redisHits);
                    bySource.put("redis", redisHits.size());
                    List<String> stillMissing = missing.stream().filter(s -> !redisHits.containsKey(s)).toList();
                    return fromMarketData(stillMissing);
                })
                .map(dbHits -> {
                    found.putAll(dbHits);
                    bySource.put("db", dbHits.size());
                    List<WsTick> ordered = symbols.stream().map(found::get).filter(t -> t != null).toList();
                    return new Result(ordered, bySource, symbols.size() - ordered.size());
                });
    }

    private Mono<Map<String, WsTick>> fromRedis(List<String> symbols) {
        if (symbols.isEmpty()) {
            return Mono.just(Map.of());
        }
        return Flux.fromIterable(symbols)
                .flatMap(s -> redis.<String, String>opsForHash().entries("price:" + s)
                        .collectMap(Map.Entry::getKey, Map.Entry::getValue)
                        .filter(m -> m.containsKey("p"))
                        .map(m -> new WsTick(s, new BigDecimal(m.get("p")), Long.parseLong(m.get("ts")),
                                Long.parseLong(m.get("seq")), PriceSource.CACHE)))
                .collectMap(WsTick::s)
                .timeout(REDIS_TIMEOUT)
                .onErrorResume(e -> {
                    throttled.warn("redis", "Redis snapshot lookup failed for {} symbols, trying market-data: {}",
                            symbols.size(), e.toString());
                    return Mono.just(Map.of());
                });
    }

    private Mono<Map<String, WsTick>> fromMarketData(List<String> symbols) {
        if (symbols.isEmpty()) {
            return Mono.just(Map.of());
        }
        return marketData.get()
                .uri(b -> b.path("/internal/prices").queryParam("symbols", String.join(",", symbols)).build())
                .retrieve()
                .bodyToFlux(PriceSnapshot.class)
                .map(p -> new WsTick(p.symbol(), p.price(), p.ts(), p.seq(), PriceSource.DB))
                .collectMap(WsTick::s)
                .timeout(MARKET_DATA_TIMEOUT)
                .onErrorResume(e -> {
                    throttled.warn("market-data", "market-data snapshot lookup failed for {} symbols: {}",
                            symbols.size(), e.toString());
                    return Mono.just(Map.of());
                });
    }

    /** Small helper for logging: "memory=3 redis=1 db=0". */
    public static String describe(Map<String, Integer> bySource) {
        StringBuilder sb = new StringBuilder();
        bySource.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : " ").append(k).append('=').append(v));
        return sb.toString();
    }
}
