package com.mockstocks.exchange;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param ticksPerSecond total ticks emitted per second across all symbols
 * @param feedPath       WebSocket path of the feed
 * @param volatility     standard deviation of the per-tick relative price move (0.0005 = 0.05%)
 * @param skew           Zipf exponent for symbol popularity: 0 = uniform, higher = a few hot symbols
 * @param seed           random seed, so runs are repeatable
 */
@ConfigurationProperties("exchange")
public record ExchangeProperties(int ticksPerSecond, String feedPath, double volatility, double skew, long seed) {
}
