package com.mockstocks.streamgateway;

import com.mockstocks.common.security.JwtTokens;
import com.mockstocks.common.symbols.SymbolCatalog;
import com.mockstocks.streamgateway.ws.StreamWebSocketHandler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.handler.SimpleUrlHandlerMapping;

import java.util.Map;

@Configuration
public class GatewayConfig {

    public static final String STREAM_PATH = "/ws/stream";

    @Bean
    public JwtTokens jwtTokens(StreamProperties props) {
        return new JwtTokens(props.jwt().secret());
    }

    @Bean
    public SymbolCatalog symbolCatalog() {
        return SymbolCatalog.load();
    }

    /** Uses Boot's builder when present, so calls carry the trace (traceparent) to market-data-service. */
    @Bean
    public WebClient marketDataClient(ObjectProvider<WebClient.Builder> builder, StreamProperties props) {
        return builder.getIfAvailable(WebClient::builder).baseUrl(props.marketDataUrl()).build();
    }

    @Bean
    public HandlerMapping streamHandlerMapping(StreamWebSocketHandler handler) {
        // order -1: checked before annotated controllers
        return new SimpleUrlHandlerMapping(Map.of(STREAM_PATH, handler), -1);
    }
}
