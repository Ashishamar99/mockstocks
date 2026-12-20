package com.mockstocks.ingest;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param exchangeFeedUrl WebSocket URL of the exchange feed
 * @param tickSampleEvery 1 in N ticks is marked {@code sampled} and logged at INFO by every hop
 * @param maxTickAgeMs    ticks older than this (by exchange timestamp) are dropped as stale
 */
@ConfigurationProperties("ingest")
public record IngestProperties(String exchangeFeedUrl, int tickSampleEvery, long maxTickAgeMs) {
}
