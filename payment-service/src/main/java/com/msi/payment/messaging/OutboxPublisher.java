package com.msi.payment.messaging;

import com.msi.payment.domain.OutboxEvent;
import com.msi.payment.service.OutboxService;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jms.JmsException;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Publishes PaymentCompleted / PaymentFailed from the outbox table (at-least-once). */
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

    public int publishPending() {
        List<OutboxEvent> pending = outboxService.fetchPending(batchSize);
        int sent = 0;
        for (OutboxEvent event : pending) {
            try {
                jmsTemplate.send(event.getDestination(), session -> {
                    var message = session.createTextMessage(event.getPayload());
                    message.setStringProperty("eventId", event.getEventId());
                    message.setStringProperty("eventType", event.getEventType());
                    return message;
                });
            } catch (JmsException e) {
                log.warn("Cannot publish {} to {}: {}. Will retry.", event.getEventId(), event.getDestination(), e.getMessage());
                outboxService.markFailedAttempt(event.getId(), e.getMessage());
                break;
            }
            outboxService.markSent(event.getId());
            sent++;
        }
        return sent;
    }
}
