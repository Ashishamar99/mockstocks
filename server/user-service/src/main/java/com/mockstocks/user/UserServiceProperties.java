package com.mockstocks.user;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("mockstocks")
public record UserServiceProperties(Jwt jwt, Watchlist watchlist) {

    /** @param secret shared HS256 secret (≥ 32 bytes); @param ttl token lifetime */
    public record Jwt(String secret, Duration ttl) {
    }

    public record Watchlist(int maxSize) {
    }
}
