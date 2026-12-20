package com.mockstocks.common.model;

/**
 * Published by user-service to Kafka topic {@code watchlist-events} (key = userId) after a watchlist change.
 *
 * @param originSessionId browser-tab session ID that made the change; that tab is not told to refresh
 */
public record WatchlistEvent(String eventId, String userId, String symbol, WatchlistAction action,
                             String originSessionId, long ts, String traceId) {
}
