package com.mockstocks.streamgateway.ticks;

import com.mockstocks.common.model.Tick;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/** In-memory latest tick per symbol: the first snapshot source (~1k entries). Fed by every tick this instance reads. */
@Component
public class LastPriceCache {

    private final ConcurrentHashMap<String, Tick> latest = new ConcurrentHashMap<>();

    public void update(Tick tick) {
        latest.merge(tick.symbol(), tick, (old, neu) -> neu.seq() > old.seq() ? neu : old);
    }

    public Tick get(String symbol) {
        return latest.get(symbol);
    }

    public int size() {
        return latest.size();
    }
}
