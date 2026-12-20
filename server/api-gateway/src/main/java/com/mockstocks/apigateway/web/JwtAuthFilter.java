package com.mockstocks.apigateway.web;

import com.mockstocks.common.security.JwtClaims;
import com.mockstocks.common.security.JwtTokens;
import com.mockstocks.common.tracing.TraceKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.Optional;

/**
 * JWT check at the edge (DESIGN.md §3.6).
 * <ul>
 *   <li>Open: {@code /api/auth/**}, {@code /actuator/health}, and the static UI (anything outside {@code /api} and {@code /ws}).</li>
 *   <li>{@code /api/**}: {@code Authorization: Bearer <jwt>}, forwarded unchanged (user-service verifies it again).</li>
 *   <li>{@code /ws/**}: the {@code token} query parameter, since browsers can't set headers on a WebSocket.</li>
 * </ul>
 * Any {@code X-User-Id} sent by a client is always removed; after a successful check the gateway sets its own.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class JwtAuthFilter implements WebFilter {

    public static final String USER_ID_ATTRIBUTE = "mockstocks.userId";
    private static final Logger log = LoggerFactory.getLogger(JwtAuthFilter.class);
    private static final String BEARER = "Bearer ";

    private final JwtTokens jwt;
    private final ErrorResponses errors;

    public JwtAuthFilter(JwtTokens jwt, ErrorResponses errors) {
        this.jwt = jwt;
        this.errors = errors;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().value();

        if (isPublic(path)) {
            return chain.filter(withUserId(exchange, null));
        }
        Optional<JwtClaims> claims = jwt.verify(tokenOf(request, path));
        if (claims.isEmpty()) {
            log.info("Rejected {} {}: missing, invalid or expired token", request.getMethod(), path);
            return errors.write(exchange, HttpStatus.UNAUTHORIZED, "Missing, invalid or expired token");
        }
        String userId = claims.get().userId();
        exchange.getAttributes().put(USER_ID_ATTRIBUTE, userId);
        return chain.filter(withUserId(exchange, userId));
    }

    static boolean isPublic(String path) {
        if (path.startsWith("/api/auth/") || path.equals("/actuator/health") || path.startsWith("/actuator/health/")) {
            return true;
        }
        return !path.startsWith("/api/") && !path.equals("/api") && !path.startsWith("/ws/");
    }

    private static String tokenOf(ServerHttpRequest request, String path) {
        if (path.startsWith("/ws/")) {
            return request.getQueryParams().getFirst("token");
        }
        String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return header != null && header.startsWith(BEARER) ? header.substring(BEARER.length()) : null;
    }

    /** Strips any client-supplied X-User-Id and, if authenticated, sets the verified one. */
    private static ServerWebExchange withUserId(ServerWebExchange exchange, String userId) {
        ServerHttpRequest request = exchange.getRequest().mutate().headers(h -> {
            h.remove(TraceKeys.HEADER_USER_ID);
            if (userId != null) {
                h.set(TraceKeys.HEADER_USER_ID, userId);
            }
        }).build();
        return exchange.mutate().request(request).build();
    }
}
