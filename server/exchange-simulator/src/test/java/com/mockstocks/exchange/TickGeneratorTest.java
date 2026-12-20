package com.mockstocks.exchange;

import com.mockstocks.common.model.ExchangeTick;
import com.mockstocks.common.symbols.SymbolCatalog;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TickGeneratorTest {

    private static final long STARTUP = 1_766_212_530_000L;

    private TickGenerator generator() {
        return new TickGenerator(SymbolCatalog.load().all(), 0.0005, 0.8, 42, STARTUP);
    }

    @Test
    void seqStartsFromStartupTimeAndIncreasesPerSymbol() {
        TickGenerator gen = generator();
        Map<String, Long> last = new HashMap<>();
        for (int i = 0; i < 50_000; i++) {
            ExchangeTick t = gen.next();
            assertThat(t.seq()).isGreaterThan(STARTUP * 1000);
            Long prev = last.put(t.symbol(), t.seq());
            if (prev != null) {
                assertThat(t.seq()).isEqualTo(prev + 1);
            }
        }
    }

    @Test
    void restartKeepsSeqIncreasing() {
        long before = generator().next().seq();
        long after = new TickGenerator(SymbolCatalog.load().all(), 0.0005, 0.8, 42, STARTUP + 1).next().seq();
        assertThat(after).isGreaterThan(before);
    }

    @Test
    void pricesStayPositiveAndSkewMakesSomeSymbolsHot() {
        TickGenerator gen = generator();
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 100_000; i++) {
            ExchangeTick t = gen.next();
            assertThat(t.price()).isGreaterThan(BigDecimal.ZERO);
            counts.merge(t.symbol(), 1, Integer::sum);
        }
        int max = counts.values().stream().max(Integer::compare).orElseThrow();
        int min = counts.values().stream().min(Integer::compare).orElse(0);
        assertThat(max).isGreaterThan(10 * Math.max(min, 1));
        assertThat(counts.size()).isGreaterThan(900);
    }
}
