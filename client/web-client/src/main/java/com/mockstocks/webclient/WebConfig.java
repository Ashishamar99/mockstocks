package com.mockstocks.webclient;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

/**
 * Files served from the jar carry Last-Modified 1980 and no Cache-Control, so browsers would cache app.js for
 * months and keep running old code after a deploy. application.yml sets {@code Cache-Control: no-cache}
 * (always revalidate); this ETag filter makes that revalidation a cheap 304 when nothing changed.
 */
@Configuration
public class WebConfig {

    @Bean
    public FilterRegistrationBean<ShallowEtagHeaderFilter> etagFilter() {
        FilterRegistrationBean<ShallowEtagHeaderFilter> reg = new FilterRegistrationBean<>(new ShallowEtagHeaderFilter());
        // only real files: on "/" the filter breaks Spring Boot's welcome-page forward to index.html (empty body)
        reg.addUrlPatterns("*.html", "*.js", "*.css");
        return reg;
    }
}
