package com.mockstocks.common.ws;

import com.mockstocks.common.model.PriceSource;

import java.math.BigDecimal;

/** Compact tick sent to browsers: s=symbol, p=price, ts=exchange time, q=seq, src=source. */
public record WsTick(String s, BigDecimal p, long ts, long q, PriceSource src) {
}
