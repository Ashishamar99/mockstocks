package com.mockstocks.apigateway;

import com.mockstocks.apigateway.lb.StreamGatewayLoadBalancerConfig;
import com.mockstocks.common.security.JwtTokens;
import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@LoadBalancerClient(name = "stream-gateway", configuration = StreamGatewayLoadBalancerConfig.class)
public class GatewayConfig {

    @Bean
    public JwtTokens jwtTokens(GatewayProperties props) {
        return new JwtTokens(props.jwt().secret());
    }
}
