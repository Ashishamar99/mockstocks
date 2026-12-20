package com.mockstocks.user.watchlist;

import com.mockstocks.common.model.WatchlistAction;
import com.mockstocks.common.symbols.SymbolCatalog;
import com.mockstocks.common.symbols.SymbolInfo;
import com.mockstocks.user.UserServiceProperties;
import com.mockstocks.user.users.UserRepository;
import com.mockstocks.user.watchlist.WatchlistDtos.WatchlistItem;
import com.mockstocks.user.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class WatchlistService {

    private static final Logger log = LoggerFactory.getLogger(WatchlistService.class);

    private final WatchlistRepository watchlist;
    private final UserRepository users;
    private final SymbolCatalog catalog;
    private final ApplicationEventPublisher events;
    private final int maxSize;

    public WatchlistService(WatchlistRepository watchlist, UserRepository users, SymbolCatalog catalog,
                            ApplicationEventPublisher events, UserServiceProperties props) {
        this.watchlist = watchlist;
        this.users = users;
        this.catalog = catalog;
        this.events = events;
        this.maxSize = props.watchlist().maxSize();
    }

    @Transactional(readOnly = true)
    public List<WatchlistItem> list(UUID userId) {
        return watchlist.findByIdUserIdOrderByAddedAtAsc(userId).stream()
                .map(e -> new WatchlistItem(e.getId().symbol(),
                        catalog.find(e.getId().symbol()).map(SymbolInfo::name).orElse(e.getId().symbol()),
                        e.getAddedAt()))
                .toList();
    }

    @Transactional
    public WatchlistItem add(UUID userId, String rawSymbol, String sessionId) {
        String symbol = rawSymbol.trim().toUpperCase(Locale.ROOT);
        SymbolInfo info = catalog.find(symbol)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Unknown symbol: " + symbol));
        // lock the user row so two concurrent adds can't both pass the size check
        users.lockById(userId).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "User no longer exists"));

        WatchlistEntryId id = new WatchlistEntryId(userId, symbol);
        if (watchlist.existsById(id)) {
            throw new ApiException(HttpStatus.CONFLICT, symbol + " is already in the watchlist");
        }
        long size = watchlist.countByIdUserId(userId);
        if (size >= maxSize) {
            log.info("Watchlist add rejected: limit reached symbol={} size={}", symbol, size);
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "Watchlist limit of " + maxSize + " symbols reached");
        }
        WatchlistEntry entry = watchlist.save(new WatchlistEntry(id, Instant.now()));
        events.publishEvent(new WatchlistChanged(userId, symbol, WatchlistAction.ADDED, sessionId));
        log.info("Watchlist add symbol={} size={}", symbol, size + 1);
        return new WatchlistItem(symbol, info.name(), entry.getAddedAt());
    }

    @Transactional
    public void remove(UUID userId, String rawSymbol, String sessionId) {
        String symbol = rawSymbol.trim().toUpperCase(Locale.ROOT);
        WatchlistEntryId id = new WatchlistEntryId(userId, symbol);
        if (!watchlist.existsById(id)) {
            throw new ApiException(HttpStatus.NOT_FOUND, symbol + " is not in the watchlist");
        }
        watchlist.deleteById(id);
        events.publishEvent(new WatchlistChanged(userId, symbol, WatchlistAction.REMOVED, sessionId));
        log.info("Watchlist remove symbol={}", symbol);
    }
}
