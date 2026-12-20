package com.mockstocks.user.watchlist;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface WatchlistRepository extends JpaRepository<WatchlistEntry, WatchlistEntryId> {

    List<WatchlistEntry> findByIdUserIdOrderByAddedAtAsc(UUID userId);

    long countByIdUserId(UUID userId);

    @Modifying
    @Query("delete from WatchlistEntry w where w.id.symbol not in :symbols")
    int deleteBySymbolNotIn(List<String> symbols);
}
