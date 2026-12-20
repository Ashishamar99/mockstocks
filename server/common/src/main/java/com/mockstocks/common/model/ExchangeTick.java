package com.mockstocks.common.model;

import java.math.BigDecimal;

/** One tick as sent by the exchange on its WebSocket feed. No trace context: traces start at ingest. */
public record ExchangeTick(String symbol, BigDecimal price, long exchangeTs, long seq) {
}
