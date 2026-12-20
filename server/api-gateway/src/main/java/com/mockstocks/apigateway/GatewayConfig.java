package com.mockstocks.apigateway;

import com.mockstocks.common.security.JwtTokens;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GatewayConfig {

    @Bean
    public JwtTokens jwtTokens(GatewayProperties props) {
        return new JwtTokens(props.jwt().secret());
    }
}
