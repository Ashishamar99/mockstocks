package com.mockstocks.common.model;

import java.math.BigDecimal;

/** Latest known price of a symbol, with the source it was read from. */
public record PriceSnapshot(String symbol, BigDecimal price, long ts, long seq, PriceSource src) {
}
