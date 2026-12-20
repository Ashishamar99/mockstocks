package com.mockstocks.user;

import com.mockstocks.common.security.JwtTokens;
import com.mockstocks.common.symbols.SymbolCatalog;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
public class UserServiceConfig {

    @Bean
    public JwtTokens jwtTokens(UserServiceProperties props) {
        return new JwtTokens(props.jwt().secret());
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** Symbols are checked against the shared catalog; user-service never reads the market schema. */
    @Bean
    public SymbolCatalog symbolCatalog() {
        return SymbolCatalog.load();
    }
}
