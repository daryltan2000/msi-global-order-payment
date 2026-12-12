package com.msi.order.messaging;

import com.msi.order.domain.OutboxEvent;
import com.msi.order.service.OutboxService;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jms.JmsException;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls the outbox table and publishes committed events to ActiveMQ.
 * Delivery is at-least-once: if the app crashes between send and markSent the event is
 * sent again, which is why every consumer is idempotent on eventId.
 * Assumes a single publisher instance; scale out with SELECT ... FOR UPDATE SKIP LOCKED.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxService outboxService;
    private final JmsTemplate jmsTemplate;
    private final int batchSize;

    public OutboxPublisher(OutboxService outboxService,
                           JmsTemplate jmsTemplate,
                           @Value("${app.outbox.batch-size}") int batchSize) {
        this.outboxService = outboxService;
        this.jmsTemplate = jmsTemplate;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms}")
    public void poll() {
        try {
            publishPending();
        } catch (RuntimeException e) {
            log.error("Outbox poll failed: {}", e.toString());
        }
    }

    /** @return number of events handed to the broker */
    public int publishPending() {
        List<OutboxEvent> pending = outboxService.fetchPending(batchSize);
        int sent = 0;
        for (OutboxEvent event : pending) {
            // Cancel may have raced since we fetched; do not publish a skipped / cancelled order.
            if (!outboxService.stillPublishable(event.getId())) {
                log.info("Skipping outbox {} for aggregate {} (cancelled or already handled)",
                        event.getEventId(), event.getAggregateId());
                continue;
            }
            try {
                jmsTemplate.send(event.getDestination(), session -> {
                    var message = session.createTextMessage(event.getPayload());
                    message.setStringProperty("eventId", event.getEventId());
                    message.setStringProperty("eventType", event.getEventType());
                    return message;
                });
            } catch (JmsException e) {
                // Broker unavailable: the row stays NEW and is retried on the next poll.
                log.warn("Cannot publish {} to {}: {}. Will retry.", event.getEventId(), event.getDestination(), e.getMessage());
                outboxService.markFailedAttempt(event.getId(), e.getMessage());
                break; // preserve ordering, do not hammer a down broker
            }
            outboxService.markSent(event.getId());
            sent++;
        }
        return sent;
    }
}
