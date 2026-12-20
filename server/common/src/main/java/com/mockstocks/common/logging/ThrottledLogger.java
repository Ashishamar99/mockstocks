package com.mockstocks.common.logging;

import org.slf4j.Logger;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Logs a WARN/ERROR for a given key at most once per interval, reporting how many were suppressed.
 * Used on hot paths (1k ticks/s) where an unthrottled warning would flood the logs.
 */
public final class ThrottledLogger {

    private final Logger log;
    private final long intervalNanos;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public ThrottledLogger(Logger log, long intervalMillis) {
        this.log = log;
        this.intervalNanos = intervalMillis * 1_000_000L;
    }

    public void warn(String key, String message, Object... args) {
        Window w = windows.computeIfAbsent(key, k -> new Window());
        long suppressed = w.tryAcquire(intervalNanos);
        if (suppressed >= 0) {
            log.warn(message + suffix(suppressed), args);
        }
    }

    public void error(String key, String message, Object... args) {
        Window w = windows.computeIfAbsent(key, k -> new Window());
        long suppressed = w.tryAcquire(intervalNanos);
        if (suppressed >= 0) {
            log.error(message + suffix(suppressed), args);
        }
    }

    private static String suffix(long suppressed) {
        return suppressed > 0 ? " (+" + suppressed + " similar suppressed)" : "";
    }

    private static final class Window {
        private final AtomicLong nextAllowed = new AtomicLong(Long.MIN_VALUE);
        private final AtomicLong suppressed = new AtomicLong();

        /** Returns the suppressed count if this call may log, or -1 if it must be suppressed. */
        long tryAcquire(long intervalNanos) {
            long now = System.nanoTime();
            long allowed = nextAllowed.get();
            if ((allowed == Long.MIN_VALUE || now - allowed >= 0) && nextAllowed.compareAndSet(allowed, now + intervalNanos)) {
                return suppressed.getAndSet(0);
            }
            suppressed.incrementAndGet();
            return -1;
        }
    }
}
