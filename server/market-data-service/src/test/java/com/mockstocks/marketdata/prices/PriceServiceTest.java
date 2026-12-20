package com.mockstocks.marketdata.prices;

import com.mockstocks.common.model.PriceSnapshot;
import com.mockstocks.common.model.PriceSource;
import com.mockstocks.marketdata.ticks.TickHistoryWriter;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PriceServiceTest {

    private final RedisPriceStore redis = mock(RedisPriceStore.class);
    private final TickHistoryWriter history = mock(TickHistoryWriter.class);
    private final PriceService service = new PriceService(redis, history);

    private static PriceSnapshot snap(String s, PriceSource src) {
        return new PriceSnapshot(s, BigDecimal.TEN, 1L, 1L, src);
    }

    @Test
    void usesRedisAndOnlyAsksPostgresForMisses() {
        when(redis.get(List.of("A", "B", "C"))).thenReturn(Map.of("A", snap("A", PriceSource.CACHE)));
        when(history.latest(List.of("B", "C"))).thenReturn(Map.of("B", snap("B", PriceSource.DB)));

        assertThat(service.latest(List.of("A", "B", "C")))
                .extracting(PriceSnapshot::symbol, PriceSnapshot::src)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("A", PriceSource.CACHE),
                        org.assertj.core.groups.Tuple.tuple("B", PriceSource.DB));
    }

    @Test
    void skipsPostgresWhenRedisHasEverything() {
        when(redis.get(List.of("A"))).thenReturn(Map.of("A", snap("A", PriceSource.CACHE)));
        service.latest(List.of("A"));
        verify(history, never()).latest(anyList());
    }

    @Test
    void fallsBackToPostgresWhenRedisIsDown() {
        when(redis.get(List.of("A"))).thenThrow(new QueryTimeoutException("redis down"));
        when(history.latest(List.of("A"))).thenReturn(Map.of("A", snap("A", PriceSource.DB)));
        assertThat(service.latest(List.of("A"))).extracting(PriceSnapshot::src).containsExactly(PriceSource.DB);
    }
}
