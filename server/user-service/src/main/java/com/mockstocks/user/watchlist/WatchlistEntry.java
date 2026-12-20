package com.mockstocks.user.watchlist;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "watchlist")
public class WatchlistEntry {

    @EmbeddedId
    private WatchlistEntryId id;

    @Column(name = "added_at", nullable = false)
    private Instant addedAt;

    protected WatchlistEntry() {
    }

    public WatchlistEntry(WatchlistEntryId id, Instant addedAt) {
        this.id = id;
        this.addedAt = addedAt;
    }

    public WatchlistEntryId getId() {
        return id;
    }

    public Instant getAddedAt() {
        return addedAt;
    }
}
