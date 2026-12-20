package com.mockstocks.ingest;

import com.mockstocks.common.model.ExchangeTick;
import com.mockstocks.common.symbols.SymbolCatalog;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Optional;

/** Rejects ticks with an unknown symbol, a non-positive price or a missing timestamp/seq. */
@Component
public class TickValidator {

    private final SymbolCatalog catalog;

    public TickValidator(SymbolCatalog catalog) {
        this.catalog = catalog;
    }

    /** @return the rejection reason, or empty if the tick is valid */
    public Optional<String> validate(ExchangeTick tick) {
        if (tick.symbol() == null || !catalog.contains(tick.symbol())) {
            return Optional.of("unknown symbol");
        }
        if (tick.price() == null || tick.price().compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.of("non-positive price");
        }
        if (tick.exchangeTs() <= 0) {
            return Optional.of("missing exchange timestamp");
        }
        if (tick.seq() <= 0) {
            return Optional.of("missing seq");
        }
        return Optional.empty();
    }
}
