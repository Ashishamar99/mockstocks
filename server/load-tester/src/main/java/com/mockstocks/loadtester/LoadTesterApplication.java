package com.mockstocks.loadtester;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import reactor.core.publisher.Hooks;

@SpringBootApplication
public class LoadTesterApplication {

    public static void main(String[] args) {
        // keep trace IDs in the MDC across Reactor thread switches
        Hooks.enableAutomaticContextPropagation();
        SpringApplication.run(LoadTesterApplication.class, args);
    }
}
