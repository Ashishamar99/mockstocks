package com.mockstocks.ingest;

import org.junit.jupiter.api.Test;

import static com.mockstocks.ingest.SequenceGuard.Result.GAP;
import static com.mockstocks.ingest.SequenceGuard.Result.IN_ORDER;
import static com.mockstocks.ingest.SequenceGuard.Result.RESYNC;
import static com.mockstocks.ingest.SequenceGuard.Result.STALE;
import static org.assertj.core.api.Assertions.assertThat;

class SequenceGuardTest {

    private final SequenceGuard guard = new SequenceGuard();

    @Test
    void firstTickAndNextSeqAreInOrder() {
        assertThat(guard.check("JIO", 100)).isEqualTo(IN_ORDER);
        assertThat(guard.check("JIO", 101)).isEqualTo(IN_ORDER);
    }

    @Test
    void duplicateAndOlderSeqAreStale() {
        guard.check("JIO", 100);
        assertThat(guard.check("JIO", 100)).isEqualTo(STALE);
        assertThat(guard.check("JIO", 99)).isEqualTo(STALE);
        assertThat(guard.lastAccepted("JIO")).isEqualTo(100);
    }

    @Test
    void jumpForwardIsAcceptedAsGap() {
        guard.check("JIO", 100);
        assertThat(guard.check("JIO", 105)).isEqualTo(GAP);
        assertThat(guard.check("JIO", 106)).isEqualTo(IN_ORDER);
    }

    @Test
    void symbolsAreTrackedIndependently() {
        guard.check("JIO", 100);
        assertThat(guard.check("TCS", 5)).isEqualTo(IN_ORDER);
    }

    @Test
    void firstJumpAfterReconnectIsResyncNotGap() {
        guard.check("JIO", 100);
        guard.newFeedSession();
        assertThat(guard.check("JIO", 5_000)).isEqualTo(RESYNC);
        assertThat(guard.check("JIO", 5_002)).isEqualTo(GAP);
        assertThat(guard.check("JIO", 4_000)).isEqualTo(STALE);
    }
}
