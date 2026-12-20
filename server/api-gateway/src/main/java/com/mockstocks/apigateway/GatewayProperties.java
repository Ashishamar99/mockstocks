package com.mockstocks.apigateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("mockstocks")
public record GatewayProperties(Jwt jwt) {

    public record Jwt(String secret) {
    }
}
