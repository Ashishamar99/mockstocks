package com.mockstocks.ingest;

import com.mockstocks.common.symbols.SymbolCatalog;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class IngestConfig {

    @Bean
    public SymbolCatalog symbolCatalog() {
        return SymbolCatalog.load();
    }
}
