package com.mockstocks.ingest;

import com.mockstocks.common.model.ExchangeTick;
import com.mockstocks.common.symbols.SymbolCatalog;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class TickValidatorTest {

    private final TickValidator validator = new TickValidator(SymbolCatalog.load());

    @Test
    void acceptsValidTick() {
        assertThat(validator.validate(new ExchangeTick("JIO", new BigDecimal("130.05"), 1L, 1L))).isEmpty();
    }

    @Test
    void rejectsUnknownSymbol() {
        assertThat(validator.validate(new ExchangeTick("NOPE123", BigDecimal.ONE, 1L, 1L))).contains("unknown symbol");
    }

    @Test
    void rejectsNonPositivePrice() {
        assertThat(validator.validate(new ExchangeTick("JIO", BigDecimal.ZERO, 1L, 1L))).contains("non-positive price");
    }

    @Test
    void rejectsMissingTimestampAndSeq() {
        assertThat(validator.validate(new ExchangeTick("JIO", BigDecimal.ONE, 0L, 1L))).contains("missing exchange timestamp");
        assertThat(validator.validate(new ExchangeTick("JIO", BigDecimal.ONE, 1L, 0L))).contains("missing seq");
    }
}
