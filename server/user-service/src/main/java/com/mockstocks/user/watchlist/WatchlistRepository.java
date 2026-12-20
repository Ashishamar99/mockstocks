package com.mockstocks.user.watchlist;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface WatchlistRepository extends JpaRepository<WatchlistEntry, WatchlistEntryId> {

    List<WatchlistEntry> findByIdUserIdOrderByAddedAtAsc(UUID userId);

    long countByIdUserId(UUID userId);
}
