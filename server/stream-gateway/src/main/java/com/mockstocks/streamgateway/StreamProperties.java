package com.mockstocks.streamgateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("mockstocks")
public record StreamProperties(Jwt jwt, String marketDataUrl, Stream stream) {

    public record Jwt(String secret) {
    }

    /**
     * @param instanceId          name of this instance in logs (sg-1, sg-2, …)
     * @param flushIntervalMs     how often pending ticks are sent to each client, one frame per flush
     * @param slowConsumerFlushes a client still behind after this many flushes in a row is disconnected (1013)
     * @param maxSubscriptions    symbols per connection
     * @param pingIntervalSeconds server WebSocket ping interval
     * @param idleTimeoutSeconds  a client that sends nothing for this long is disconnected
     */
    public record Stream(String instanceId, int flushIntervalMs, int slowConsumerFlushes, int maxSubscriptions,
                         int pingIntervalSeconds, int idleTimeoutSeconds) {
    }
}
