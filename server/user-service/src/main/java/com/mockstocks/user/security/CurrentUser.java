package com.mockstocks.user.security;

import com.mockstocks.common.security.JwtClaims;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

/** The authenticated user of the current request (set by {@link JwtAuthenticationFilter}). */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static UUID id() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof JwtClaims claims)) {
            throw new IllegalStateException("No authenticated user");
        }
        return UUID.fromString(claims.userId());
    }
}
