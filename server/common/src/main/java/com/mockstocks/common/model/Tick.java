package com.mockstocks.common.model;

import java.math.BigDecimal;

/**
 * A validated, ordered tick as published to Kafka topic {@code ticks} (key = symbol).
 *
 * @param traceId 32-hex trace ID created by ingest-service for this tick
 * @param sampled true for 1-in-N ticks that every hop logs at INFO (see DESIGN.md §9)
 */
public record Tick(String symbol, BigDecimal price, long exchangeTs, long seq,
                   long ingestTs, String traceId, boolean sampled) {
}
