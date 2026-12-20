package com.mockstocks.marketdata.prices;

import com.mockstocks.common.model.PriceSnapshot;
import com.mockstocks.common.model.PriceSource;
import com.mockstocks.common.model.Tick;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Latest price per symbol in Redis: hash {@code price:{symbol}} with fields {@code p}, {@code ts}, {@code seq}.
 * Writes go through a Lua script that only applies a tick newer than the stored one, so the price never goes
 * backwards even if records are redelivered or arrive late. All commands of a batch are pipelined.
 */
@Component
public class RedisPriceStore {

    public static final String KEY_PREFIX = "price:";

    private static final byte[] SET_IF_NEWER = """
            local cur = redis.call('HGET', KEYS[1], 'seq')
            if (not cur) or tonumber(ARGV[3]) > tonumber(cur) then
              redis.call('HSET', KEYS[1], 'p', ARGV[1], 'ts', ARGV[2], 'seq', ARGV[3])
              return 1
            end
            return 0
            """.getBytes(StandardCharsets.UTF_8);

    private final StringRedisTemplate redis;

    public RedisPriceStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** @return how many symbols were actually updated (older ticks are ignored) */
    public int updateLatest(Collection<Tick> latestPerSymbol) {
        if (latestPerSymbol.isEmpty()) {
            return 0;
        }
        List<Object> results = redis.executePipelined((RedisCallback<Object>) connection -> {
            for (Tick t : latestPerSymbol) {
                connection.scriptingCommands().eval(SET_IF_NEWER, ReturnType.INTEGER, 1,
                        bytes(KEY_PREFIX + t.symbol()), bytes(t.price().toPlainString()),
                        bytes(Long.toString(t.exchangeTs())), bytes(Long.toString(t.seq())));
            }
            return null;
        });
        int updated = 0;
        for (Object r : results) {
            if (r instanceof Long l && l == 1L) {
                updated++;
            }
        }
        return updated;
    }

    /** Pipelined lookup. Symbols without a stored price are absent from the result. */
    public Map<String, PriceSnapshot> get(List<String> symbols) {
        List<Object> results = redis.executePipelined((RedisCallback<Object>) connection -> {
            for (String s : symbols) {
                hgetAll(connection, s);
            }
            return null;
        });
        Map<String, PriceSnapshot> out = new HashMap<>();
        for (int i = 0; i < symbols.size(); i++) {
            if (results.get(i) instanceof Map<?, ?> m && !m.isEmpty()) {
                out.put(symbols.get(i), new PriceSnapshot(symbols.get(i), new BigDecimal((String) m.get("p")),
                        Long.parseLong((String) m.get("ts")), Long.parseLong((String) m.get("seq")), PriceSource.CACHE));
            }
        }
        return out;
    }

    private static void hgetAll(RedisConnection connection, String symbol) {
        connection.hashCommands().hGetAll(bytes(KEY_PREFIX + symbol));
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
