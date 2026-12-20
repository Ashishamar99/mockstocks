package com.mockstocks.user.auth;

import com.mockstocks.common.security.JwtTokens;
import com.mockstocks.user.UserServiceProperties;
import com.mockstocks.user.auth.AuthDtos.LoginResponse;
import com.mockstocks.user.auth.AuthDtos.RegisterRequest;
import com.mockstocks.user.users.UserDto;
import com.mockstocks.user.users.UserEntity;
import com.mockstocks.user.users.UserRepository;
import com.mockstocks.user.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtTokens jwt;
    private final UserServiceProperties props;
    /** Compared against when the email is unknown, so a miss takes as long as a wrong password. */
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder encoder, JwtTokens jwt, UserServiceProperties props) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
        this.props = props;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    public UserDto register(RegisterRequest req) {
        String email = normalize(req.email());
        if (users.existsByEmail(email)) {
            log.info("Registration rejected: email already registered ({})", mask(email));
            throw new ApiException(HttpStatus.CONFLICT, "Email is already registered");
        }
        UserEntity user = new UserEntity(UUID.randomUUID(), req.name().trim(), email, encoder.encode(req.password()),
                Instant.now());
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // two registrations raced past the exists check; the unique index decided
            throw new ApiException(HttpStatus.CONFLICT, "Email is already registered");
        }
        log.info("User registered userId={} email={}", user.getId(), mask(email));
        return UserDto.of(user);
    }

    public LoginResponse login(String rawEmail, String password) {
        String email = normalize(rawEmail);
        Optional<UserEntity> user = users.findByEmail(email);
        boolean ok = encoder.matches(password, user.map(UserEntity::getPasswordHash).orElse(dummyHash));
        if (user.isEmpty() || !ok) {
            log.info("Login failed email={}", mask(email));
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        UserEntity u = user.get();
        String token = jwt.issue(u.getId().toString(), u.getEmail(), u.getName(), props.jwt().ttl());
        log.info("Login succeeded userId={}", u.getId());
        return new LoginResponse(token, props.jwt().ttl().toSeconds(), UserDto.of(u));
    }

    static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /** a***@example.com: enough to correlate logs without writing full emails to disk. */
    static String mask(String email) {
        int at = email.indexOf('@');
        return at <= 0 ? "***" : email.charAt(0) + "***" + email.substring(at);
    }
}
