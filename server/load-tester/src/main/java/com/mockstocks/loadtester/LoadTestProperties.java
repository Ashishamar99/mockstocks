package com.mockstocks.loadtester;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param baseUrl          api-gateway URL
 * @param clients          WebSocket connections to open
 * @param symbolsPerClient symbols each client subscribes to (random, max 100)
 * @param rampSeconds      spread connection opening over this many seconds
 * @param durationSeconds  how long to measure after the ramp
 * @param email            test account (registered if missing)
 * @param password         test account password
 */
@ConfigurationProperties("load-test")
public record LoadTestProperties(String baseUrl, int clients, int symbolsPerClient, int rampSeconds,
                                 int durationSeconds, String email, String password) {
}
