package com.mockstocks.apigateway.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EdgeRulesTest {

    @Test
    void publicPaths() {
        assertThat(JwtAuthFilter.isPublic("/")).isTrue();
        assertThat(JwtAuthFilter.isPublic("/index.html")).isTrue();
        assertThat(JwtAuthFilter.isPublic("/app.js")).isTrue();
        assertThat(JwtAuthFilter.isPublic("/api/auth/login")).isTrue();
        assertThat(JwtAuthFilter.isPublic("/api/auth/register")).isTrue();
        assertThat(JwtAuthFilter.isPublic("/actuator/health")).isTrue();
    }

    @Test
    void protectedPaths() {
        assertThat(JwtAuthFilter.isPublic("/api/watchlist")).isFalse();
        assertThat(JwtAuthFilter.isPublic("/api/symbols")).isFalse();
        assertThat(JwtAuthFilter.isPublic("/api/prices")).isFalse();
        assertThat(JwtAuthFilter.isPublic("/api/users/me")).isFalse();
        assertThat(JwtAuthFilter.isPublic("/api")).isFalse();
        assertThat(JwtAuthFilter.isPublic("/ws/stream")).isFalse();
        assertThat(JwtAuthFilter.isPublic("/api/authx")).isFalse();
    }

    @Test
    void redactsTokenFromAccessLog() {
        assertThat(EdgeFilter.redact("/ws/stream", "token=eyJabc.def.ghi&sid=tab-1"))
                .isEqualTo("/ws/stream?token=***&sid=tab-1");
        assertThat(EdgeFilter.redact("/ws/stream", "sid=tab-1&TOKEN=x")).isEqualTo("/ws/stream?sid=tab-1&TOKEN=***");
        assertThat(EdgeFilter.redact("/api/prices", "symbols=JIO")).isEqualTo("/api/prices?symbols=JIO");
        assertThat(EdgeFilter.redact("/api/watchlist", null)).isEqualTo("/api/watchlist");
    }
}
