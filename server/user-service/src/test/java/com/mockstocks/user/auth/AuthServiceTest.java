package com.mockstocks.user.auth;

import com.mockstocks.common.security.JwtTokens;
import com.mockstocks.user.UserServiceProperties;
import com.mockstocks.user.auth.AuthDtos.RegisterRequest;
import com.mockstocks.user.users.UserEntity;
import com.mockstocks.user.users.UserRepository;
import com.mockstocks.user.web.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private static final String SECRET = "test-secret-test-secret-test-secret!!";
    private final UserRepository users = mock(UserRepository.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final JwtTokens jwt = new JwtTokens(SECRET);
    private final AuthService auth = new AuthService(users, encoder, jwt,
            new UserServiceProperties(new UserServiceProperties.Jwt(SECRET, Duration.ofMinutes(60)),
                    new UserServiceProperties.Watchlist(100)));

    @Test
    void loginIssuesTokenForCorrectPasswordAndEmailIsCaseInsensitive() {
        UUID id = UUID.randomUUID();
        when(users.findByEmail("ash@example.com")).thenReturn(Optional.of(
                new UserEntity(id, "Ash", "ash@example.com", encoder.encode("password1"), Instant.now())));

        var res = auth.login("  ASH@Example.com ", "password1");

        assertThat(res.expiresIn()).isEqualTo(3600);
        assertThat(jwt.verify(res.token())).get().satisfies(c -> {
            assertThat(c.userId()).isEqualTo(id.toString());
            assertThat(c.name()).isEqualTo("Ash");
        });
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSame401() {
        when(users.findByEmail("ash@example.com")).thenReturn(Optional.of(
                new UserEntity(UUID.randomUUID(), "Ash", "ash@example.com", encoder.encode("password1"), Instant.now())));
        when(users.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> auth.login("ash@example.com", "wrong-pass"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(e.getMessage()).isEqualTo("Invalid email or password");
                });
        assertThatThrownBy(() -> auth.login("nobody@example.com", "password1"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).isEqualTo("Invalid email or password"));
    }

    @Test
    void duplicateEmailIsRejected() {
        when(users.existsByEmail("ash@example.com")).thenReturn(true);
        assertThatThrownBy(() -> auth.register(new RegisterRequest("Ash", "Ash@example.com", "password1")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void masksEmailForLogs() {
        assertThat(AuthService.mask("ashish@example.com")).isEqualTo("a***@example.com");
        assertThat(AuthService.mask("bad")).isEqualTo("***");
    }
}
