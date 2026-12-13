package com.msi.payment.messaging;

import org.apache.activemq.RedeliveryPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jms.activemq.ActiveMQConnectionFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Redelivery policy (defaults): 5 redeliveries, 2s initial delay, x2 exponential back-off
 * (2s, 4s, 8s, 16s, 32s). After that the broker moves the message to DLQ.order.created.
 */
@Configuration
public class JmsConfig {

    @Bean
    ActiveMQConnectionFactoryCustomizer redeliveryPolicyCustomizer(
            @Value("${app.jms.redelivery.max-redeliveries}") int maxRedeliveries,
            @Value("${app.jms.redelivery.initial-delay-ms}") long initialDelayMs,
            @Value("${app.jms.redelivery.backoff-multiplier}") double backoffMultiplier,
            @Value("${app.jms.redelivery.use-exponential-backoff}") boolean exponential) {
        return factory -> {
            RedeliveryPolicy policy = new RedeliveryPolicy();
            policy.setMaximumRedeliveries(maxRedeliveries);
            policy.setInitialRedeliveryDelay(initialDelayMs);
            policy.setRedeliveryDelay(initialDelayMs);
            policy.setUseExponentialBackOff(exponential);
            policy.setBackOffMultiplier(backoffMultiplier);
            factory.setRedeliveryPolicy(policy);
        };
    }
}
