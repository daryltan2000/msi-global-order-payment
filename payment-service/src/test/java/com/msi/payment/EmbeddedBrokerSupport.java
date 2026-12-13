package com.msi.payment;

import jakarta.jms.TextMessage;
import org.apache.activemq.broker.BrokerService;
import org.apache.activemq.broker.region.policy.IndividualDeadLetterStrategy;
import org.apache.activemq.broker.region.policy.PolicyEntry;
import org.apache.activemq.broker.region.policy.PolicyMap;
import org.springframework.jms.core.JmsTemplate;

/**
 * Starts one in-JVM ActiveMQ broker configured like the docker one
 * (individual dead letter queues named DLQ.&lt;queue&gt;).
 */
public abstract class EmbeddedBrokerSupport {

    private static final BrokerService BROKER = startBroker();

    private static BrokerService startBroker() {
        try {
            BrokerService broker = new BrokerService();
            broker.setBrokerName("localhost");
            broker.setPersistent(false);
            broker.setUseJmx(false);
            broker.setUseShutdownHook(false);
            broker.setSchedulerSupport(false);

            IndividualDeadLetterStrategy dlq = new IndividualDeadLetterStrategy();
            dlq.setQueuePrefix("DLQ.");
            dlq.setUseQueueForQueueMessages(true);
            PolicyEntry entry = new PolicyEntry();
            entry.setQueue(">");
            entry.setDeadLetterStrategy(dlq);
            PolicyMap map = new PolicyMap();
            map.setDefaultEntry(entry);
            broker.setDestinationPolicy(map);

            broker.start();
            broker.waitUntilStarted();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    broker.stop();
                } catch (Exception ignored) {
                    // JVM is exiting
                }
            }));
            return broker;
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    protected static void send(JmsTemplate jms, String queue, String body) {
        jms.send(queue, session -> session.createTextMessage(body));
    }

    /** Receives one text message or null after the template's receive timeout. */
    protected static String receiveText(JmsTemplate jms, String queue) throws Exception {
        var message = jms.receive(queue);
        return message == null ? null : ((TextMessage) message).getText();
    }

    protected static void drain(JmsTemplate jms, String queue) {
        long old = jms.getReceiveTimeout();
        jms.setReceiveTimeout(200);
        try {
            while (jms.receive(queue) != null) {
                // discard
            }
        } finally {
            jms.setReceiveTimeout(old);
        }
    }
}
