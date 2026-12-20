package com.mockstocks.common.security;

import java.time.Instant;

public record JwtClaims(String userId, String email, String name, Instant expiresAt) {
}
