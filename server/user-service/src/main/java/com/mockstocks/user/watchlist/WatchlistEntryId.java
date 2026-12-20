package com.mockstocks.user.watchlist;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.UUID;

@Embeddable
public record WatchlistEntryId(@Column(name = "user_id") UUID userId, @Column(name = "symbol") String symbol)
        implements Serializable {
}
