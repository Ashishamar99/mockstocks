package com.mockstocks.apigateway.lb;

import org.springframework.boot.convert.DurationStyle;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;

/**
 * Load-balancer configuration for {@code stream-gateway} (registered with {@code @LoadBalancerClient}; deliberately
 * not a {@code @Configuration}, so it only applies to that client's child context).
 */
public class StreamGatewayLoadBalancerConfig {

    @Bean
    public ServiceInstanceListSupplier healthyInstances(ReactiveDiscoveryClient discovery, WebClient.Builder webClient,
                                                        Environment env) {
        String serviceId = env.getProperty(LoadBalancerClientFactory.PROPERTY_NAME);
        // parsed here: the load balancer's child context has no Spring Boot converters for "2s"-style values
        Duration interval = DurationStyle.detectAndParse(env.getProperty("mockstocks.stream-gateway.health-interval", "2s"));
        return new HealthyInstancesSupplier(serviceId, discovery, webClient.build(), interval);
    }
}
