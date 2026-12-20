package com.mockstocks.user.watchlist;

import com.mockstocks.common.model.WatchlistAction;

import java.util.UUID;

/** Spring application event raised inside the watchlist transaction; published to Kafka only after commit. */
public record WatchlistChanged(UUID userId, String symbol, WatchlistAction action, String originSessionId) {
}
