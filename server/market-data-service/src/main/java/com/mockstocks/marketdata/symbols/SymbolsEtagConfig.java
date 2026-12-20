package com.mockstocks.marketdata.symbols;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

/** ETag on the symbol list, so the browser's revalidation is a cheap 304 when the list hasn't changed. */
@Configuration
public class SymbolsEtagConfig {

    @Bean
    public FilterRegistrationBean<ShallowEtagHeaderFilter> symbolsEtagFilter() {
        FilterRegistrationBean<ShallowEtagHeaderFilter> reg = new FilterRegistrationBean<>(new ShallowEtagHeaderFilter());
        reg.addUrlPatterns("/api/symbols");
        return reg;
    }
}
