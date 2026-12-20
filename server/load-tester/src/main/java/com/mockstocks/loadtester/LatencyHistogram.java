package com.mockstocks.loadtester;

import java.util.concurrent.atomic.AtomicLongArray;

/** Lock-free millisecond histogram (0–9,999 ms; larger values land in the last bucket). */
final class LatencyHistogram {

    private static final int MAX_MS = 10_000;
    private final AtomicLongArray buckets = new AtomicLongArray(MAX_MS);

    void record(long ms) {
        buckets.incrementAndGet((int) Math.max(0, Math.min(MAX_MS - 1, ms)));
    }

    /** Snapshot and reset. */
    long[] drain() {
        long[] copy = new long[MAX_MS];
        for (int i = 0; i < MAX_MS; i++) {
            copy[i] = buckets.getAndSet(i, 0);
        }
        return copy;
    }

    static long count(long[] h) {
        long n = 0;
        for (long c : h) {
            n += c;
        }
        return n;
    }

    static long percentile(long[] h, double p) {
        long total = count(h);
        if (total == 0) {
            return -1;
        }
        long rank = (long) Math.ceil(p * total);
        long seen = 0;
        for (int i = 0; i < h.length; i++) {
            seen += h[i];
            if (seen >= rank) {
                return i;
            }
        }
        return h.length - 1;
    }

    static void merge(long[] into, long[] from) {
        for (int i = 0; i < into.length; i++) {
            into[i] += from[i];
        }
    }
}
