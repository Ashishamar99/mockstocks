package com.mockstocks.ingest;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;
import reactor.core.publisher.Hooks;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class IngestServiceApplication {

    public static void main(String[] args) {
        // keep trace IDs in the MDC across Reactor thread switches
        Hooks.enableAutomaticContextPropagation();
        SpringApplication.run(IngestServiceApplication.class, args);
    }
}
