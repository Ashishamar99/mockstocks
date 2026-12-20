package com.mockstocks.ingest;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * The "sorter": keeps the last accepted {@code seq} per symbol.
 * A tick with {@code seq <= last} is a duplicate or arrived out of order and is dropped; a jump forward
 * is accepted but reported as a gap.
 *
 * <p>After a feed reconnect ({@link #newFeedSession()}), the first tick of each symbol is a resync, not a gap:
 * ticks emitted while disconnected are gone, and a restarted exchange starts a new seq range.
 * {@link #check} runs on the single ingest pipeline thread; only the session counter is shared.
 */
@Component
public class SequenceGuard {

    public enum Result {
        /** next in sequence, or the first tick seen for the symbol */
        IN_ORDER,
        /** first tick of the symbol since a feed reconnect; accepted */
        RESYNC,
        /** accepted, but one or more seqs were skipped within one feed session */
        GAP,
        /** dropped: seq not greater than the last accepted one */
        STALE
    }

    private record Last(long seq, int session) {
    }

    private final Map<String, Last> last = new HashMap<>();
    private volatile int session;

    /** Called when a new feed connection is established. */
    public void newFeedSession() {
        session++;
    }

    public Result check(String symbol, long seq) {
        int current = session;
        Last prev = last.get(symbol);
        if (prev != null && seq <= prev.seq()) {
            return Result.STALE;
        }
        last.put(symbol, new Last(seq, current));
        if (prev == null || seq == prev.seq() + 1) {
            return Result.IN_ORDER;
        }
        return prev.session() != current ? Result.RESYNC : Result.GAP;
    }

    /** @return the last accepted seq for the symbol, or 0 if none yet */
    public long lastAccepted(String symbol) {
        Last prev = last.get(symbol);
        return prev == null ? 0 : prev.seq();
    }
}
