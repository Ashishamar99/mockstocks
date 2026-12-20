package com.mockstocks.streamgateway.ticks;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.stereotype.Component;

/**
 * DOWN until the tick listener has Kafka partitions. Until then this instance would accept clients but send them
 * nothing, so api-gateway's health-checked load balancer must not route here yet.
 */
@Component("tickFeed")
public class TickFeedHealthIndicator implements HealthIndicator {

    private final KafkaListenerEndpointRegistry registry;

    public TickFeedHealthIndicator(KafkaListenerEndpointRegistry registry) {
        this.registry = registry;
    }

    @Override
    public Health health() {
        MessageListenerContainer ticks = registry.getListenerContainer("ticks");
        int partitions = ticks == null || ticks.getAssignedPartitions() == null ? 0 : ticks.getAssignedPartitions().size();
        return partitions > 0
                ? Health.up().withDetail("assignedPartitions", partitions).build()
                : Health.down().withDetail("reason", "no tick partitions assigned yet").build();
    }
}
