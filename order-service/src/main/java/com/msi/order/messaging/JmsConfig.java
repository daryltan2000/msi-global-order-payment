package com.msi.order.messaging;

import org.apache.activemq.RedeliveryPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jms.activemq.ActiveMQConnectionFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Client-side redelivery: when a listener throws, its transacted session rolls back and
 * ActiveMQ redelivers after a growing delay. Once max-redeliveries is exceeded the broker
 * moves the message to the dead letter queue (DLQ.&lt;queue&gt; - see activemq/Dockerfile).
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
