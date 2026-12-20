package com.mockstocks.exchange;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.reactive.handler.SimpleUrlHandlerMapping;

import java.util.Map;

@Configuration
public class WebSocketConfig {

    @Bean
    public HandlerMapping feedHandlerMapping(ExchangeProperties props, FeedWebSocketHandler handler) {
        // order -1: checked before annotated controllers
        return new SimpleUrlHandlerMapping(Map.of(props.feedPath(), handler), -1);
    }
}
