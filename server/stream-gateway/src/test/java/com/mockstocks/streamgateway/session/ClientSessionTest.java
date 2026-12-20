package com.mockstocks.streamgateway.session;

import com.mockstocks.common.model.PriceSource;
import com.mockstocks.common.model.Tick;
import com.mockstocks.common.ws.WsTick;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.socket.CloseStatus;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static com.mockstocks.streamgateway.session.ClientSession.FlushResult.IDLE;
import static com.mockstocks.streamgateway.session.ClientSession.FlushResult.SENT;
import static com.mockstocks.streamgateway.session.ClientSession.FlushResult.SKIPPED;
import static com.mockstocks.streamgateway.session.ClientSession.FlushResult.SLOW;
import static org.assertj.core.api.Assertions.assertThat;

class ClientSessionTest {

    private final List<CloseStatus> closes = new ArrayList<>();
    private final ClientSession session = new ClientSession("s1", "u1", "tab-1", null, JsonMapper.builder().build(), closes::add);
    private final List<String> frames = new ArrayList<>();

    private static Tick tick(String symbol, long seq, String price) {
        return new Tick(symbol, new BigDecimal(price), seq, seq, seq, "t", false);
    }

    private void connectReader() {
        session.outbound().subscribe(frames::add);
    }

    @Test
    void mergesToNewestTickPerSymbolAndSendsOneFrame() {
        connectReader();
        session.addSymbols(List.of("JIO", "TCS"));
        assertThat(session.offer(tick("JIO", 1, "130.00"))).isFalse();
        assertThat(session.offer(tick("JIO", 2, "130.05"))).isTrue();
        session.offer(tick("TCS", 7, "4000.00"));

        List<List<WsTick>> sent = new ArrayList<>();
        assertThat(session.flush(100, sent::add)).isEqualTo(SENT);

        assertThat(frames).hasSize(1);
        assertThat(frames.getFirst()).startsWith("{\"type\":\"ticks\"");
        assertThat(sent.getFirst()).extracting(WsTick::s, WsTick::q)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("JIO", 2L), org.assertj.core.groups.Tuple.tuple("TCS", 7L));
        assertThat(session.flush(100, sent::add)).isEqualTo(IDLE);
    }

    @Test
    void ignoresTicksForUnsubscribedSymbols() {
        connectReader();
        session.addSymbols(List.of("JIO"));
        session.offer(tick("TCS", 1, "1.00"));
        assertThat(session.flush(100, b -> { })).isEqualTo(IDLE);
    }

    @Test
    void neverSendsAnOlderPriceAfterANewerOne() {
        connectReader();
        session.addSymbols(List.of("JIO"));
        session.offer(tick("JIO", 10, "130.00"));
        session.flush(100, b -> { });

        // a slow snapshot (seq 5) arrives after live seq 10 was sent: dropped
        assertThat(session.sendSnapshot(List.of(new WsTick("JIO", BigDecimal.ONE, 5, 5, PriceSource.CACHE)))).isZero();
        // a newer snapshot is sent
        assertThat(session.sendSnapshot(List.of(new WsTick("JIO", BigDecimal.ONE, 11, 11, PriceSource.CACHE)))).isEqualTo(1);
        // and a live tick older than that snapshot is dropped
        session.offer(tick("JIO", 9, "1.00"));
        assertThat(session.flush(100, b -> { })).isEqualTo(IDLE);
        assertThat(frames).hasSize(2);
    }

    @Test
    void skipsFlushWhileClientIsBehindAndReportsSlowAfterLimit() {
        // nobody reads the outbound frames: they pile up like a client that stopped reading
        session.addSymbols(List.of("JIO"));
        long seq = 1;
        session.offer(tick("JIO", seq++, "1.00"));
        assertThat(session.flush(3, b -> { })).isEqualTo(SENT);
        session.offer(tick("JIO", seq++, "1.00"));
        assertThat(session.flush(3, b -> { })).isEqualTo(SENT);

        session.offer(tick("JIO", seq++, "1.00"));
        assertThat(session.flush(3, b -> { })).isEqualTo(SKIPPED);
        assertThat(session.flush(3, b -> { })).isEqualTo(SKIPPED);
        assertThat(session.flush(3, b -> { })).isEqualTo(SLOW);
    }

    @Test
    void unsubscribeClearsPendingAndSeqSoResubscribeGetsAFreshSnapshot() {
        connectReader();
        session.addSymbols(List.of("JIO"));
        session.sendSnapshot(List.of(new WsTick("JIO", BigDecimal.ONE, 10, 10, PriceSource.CACHE)));
        session.removeSymbols(List.of("JIO"));
        session.addSymbols(List.of("JIO"));
        assertThat(session.sendSnapshot(List.of(new WsTick("JIO", BigDecimal.ONE, 10, 10, PriceSource.CACHE)))).isEqualTo(1);
    }

    @Test
    void closeIsIdempotent() {
        session.close(CloseStatus.GOING_AWAY);
        session.close(CloseStatus.GOING_AWAY);
        assertThat(closes).containsExactly(CloseStatus.GOING_AWAY);
        assertThat(session.emit("x")).isFalse();
    }
}
