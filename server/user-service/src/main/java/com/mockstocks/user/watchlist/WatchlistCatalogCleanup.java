package com.mockstocks.user.watchlist;

import com.mockstocks.common.symbols.SymbolCatalog;
import com.mockstocks.common.symbols.SymbolInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * On startup, removes watchlist entries whose symbol is no longer in the catalog (e.g. after the symbol list
 * changed). Otherwise the browser would subscribe to an unknown symbol and the stream would reject the request.
 */
@Component
public class WatchlistCatalogCleanup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(WatchlistCatalogCleanup.class);

    private final WatchlistRepository watchlist;
    private final SymbolCatalog catalog;

    public WatchlistCatalogCleanup(WatchlistRepository watchlist, SymbolCatalog catalog) {
        this.watchlist = watchlist;
        this.catalog = catalog;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<String> known = catalog.all().stream().map(SymbolInfo::symbol).toList();
        int removed = watchlist.deleteBySymbolNotIn(known);
        if (removed > 0) {
            log.warn("Removed {} watchlist entries for symbols no longer in the catalog", removed);
        } else {
            log.info("Watchlist symbols all present in the catalog ({} symbols)", known.size());
        }
    }
}
