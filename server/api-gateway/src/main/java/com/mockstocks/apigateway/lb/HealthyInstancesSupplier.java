package com.mockstocks.apigateway.lb;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.ReactiveDiscoveryClient;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The instances of a service whose {@code /actuator/health} answers 200, polled in the background every
 * {@code interval}. Requests just read the latest list, so every connection sees the same, complete answer.
 *
 * <p>Replaces Spring Cloud's health-check supplier, which runs its checks only while a request is subscribed:
 * with caching off each connection restarted the checks and took their first partial result (one instance, or
 * none), so bursts went to a single instance or got 503.
 */
public class HealthyInstancesSupplier implements ServiceInstanceListSupplier, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(HealthyInstancesSupplier.class);
    private static final Duration CHECK_TIMEOUT = Duration.ofSeconds(2);

    private final String serviceId;
    private final ReactiveDiscoveryClient discovery;
    private final WebClient webClient;
    private final Disposable poller;
    private volatile List<ServiceInstance> healthy;
    private volatile Set<String> healthyUris = Set.of();

    public HealthyInstancesSupplier(String serviceId, ReactiveDiscoveryClient discovery, WebClient webClient,
                                    Duration interval) {
        this.serviceId = serviceId;
        this.discovery = discovery;
        this.webClient = webClient;
        // until the first check completes, assume everything is up rather than refusing all traffic
        this.healthy = discovery.getInstances(serviceId).collectList().block(CHECK_TIMEOUT);
        this.poller = Flux.interval(Duration.ZERO, interval)
                .onBackpressureDrop()
                .concatMap(tick -> checkAll(), 1)
                .subscribe(this::update, e -> log.error("Health polling for {} stopped", serviceId, e));
    }

    @Override
    public String getServiceId() {
        return serviceId;
    }

    @Override
    public Flux<List<ServiceInstance>> get() {
        return Flux.just(healthy);
    }

    private Mono<List<ServiceInstance>> checkAll() {
        return discovery.getInstances(serviceId)
                .flatMap(instance -> webClient.get()
                        .uri(instance.getUri().resolve("/actuator/health"))
                        .exchangeToMono(res -> res.releaseBody().thenReturn(res.statusCode().is2xxSuccessful()))
                        .timeout(CHECK_TIMEOUT)
                        .onErrorReturn(false)
                        .filter(Boolean::booleanValue)
                        .map(ok -> instance))
                .collectList();
    }

    private void update(List<ServiceInstance> now) {
        Set<String> uris = now.stream().map(i -> i.getUri().toString()).collect(Collectors.toSet());
        if (!uris.equals(healthyUris)) {
            Set<String> before = healthyUris;
            before.stream().filter(u -> !uris.contains(u)).forEach(u -> log.warn("{} instance {} is DOWN", serviceId, u));
            uris.stream().filter(u -> !before.contains(u)).forEach(u -> log.info("{} instance {} is UP", serviceId, u));
            log.info("{} healthy instances: {}", serviceId, uris.isEmpty() ? "none" : uris);
        }
        healthyUris = uris;
        healthy = now;
    }

    @Override
    public void destroy() {
        poller.dispose();
    }
}
