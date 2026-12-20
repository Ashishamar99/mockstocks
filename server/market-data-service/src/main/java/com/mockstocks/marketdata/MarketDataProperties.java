package com.mockstocks.marketdata;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param dbBatchSize        rows per Postgres batch insert
 * @param dbFlushIntervalMs  flush at least this often even if the batch isn't full
 * @param dbQueueCapacity    ticks buffered for Postgres; when full (DB down too long) the oldest are dropped
 * @param tickRetentionHours tick history older than this is deleted hourly
 */
@ConfigurationProperties("market-data")
public record MarketDataProperties(int dbBatchSize, long dbFlushIntervalMs, int dbQueueCapacity, int tickRetentionHours) {
}
