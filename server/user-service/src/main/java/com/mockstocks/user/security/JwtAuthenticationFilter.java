package com.mockstocks.user.security;

import com.mockstocks.common.security.JwtClaims;
import com.mockstocks.common.security.JwtTokens;
import com.mockstocks.common.tracing.TraceKeys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Verifies {@code Authorization: Bearer <jwt>} itself rather than trusting an {@code X-User-Id} header, so the
 * service is safe even when reached without the api-gateway. Puts userId and the tab session ID in the MDC.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";

    private final JwtTokens jwt;

    public JwtAuthenticationFilter(JwtTokens jwt) {
        this.jwt = jwt;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        Optional<JwtClaims> claims = header != null && header.startsWith(BEARER)
                ? jwt.verify(header.substring(BEARER.length()))
                : Optional.empty();
        String sid = request.getHeader(TraceKeys.HEADER_SESSION_ID);
        try {
            claims.ifPresent(c -> {
                SecurityContextHolder.getContext().setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(c, null, List.of()));
                MDC.put(TraceKeys.MDC_USER_ID, c.userId());
            });
            if (sid != null) {
                MDC.put(TraceKeys.MDC_SESSION_ID, sid);
            }
            chain.doFilter(request, response);
        } finally {
            MDC.remove(TraceKeys.MDC_USER_ID);
            MDC.remove(TraceKeys.MDC_SESSION_ID);
        }
    }
}
