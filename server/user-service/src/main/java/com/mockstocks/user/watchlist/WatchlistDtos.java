package com.mockstocks.user.watchlist;

import jakarta.validation.constraints.NotBlank;

import java.time.Instant;

public final class WatchlistDtos {

    public record AddRequest(@NotBlank(message = "symbol is required") String symbol) {
    }

    public record WatchlistItem(String symbol, String name, Instant addedAt) {
    }

    private WatchlistDtos() {
    }
}
