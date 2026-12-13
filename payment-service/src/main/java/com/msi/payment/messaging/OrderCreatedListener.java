package com.msi.payment.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.msi.payment.event.OrderCreatedEvent;
import com.msi.payment.service.PaymentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.stereotype.Component;

/**
 * Consumes OrderCreated inside a transacted JMS session:
 * <ul>
 *   <li>success - the DB transaction commits, then the message is acknowledged;</li>
 *   <li>transient failure - exception, session rollback, broker redelivers with back-off,
 *       and after max redeliveries it lands in the DLQ;</li>
 *   <li>permanent business failure - handled in {@link PaymentService} as a PaymentFailed
 *       event, so the message is acknowledged and never retried;</li>
 *   <li>unparseable message - parked in the DLQ right away; retrying cannot fix it.</li>
 * </ul>
 * If the app crashes after the DB commit but before the ACK, the message is redelivered and
 * PaymentService finds the existing transaction, so the payment is not executed twice.
 */
@Component
public class OrderCreatedListener {

    private static final Logger log = LoggerFactory.getLogger(OrderCreatedListener.class);

    private final PaymentService paymentService;
    private final ObjectMapper objectMapper;
    private final JmsTemplate jmsTemplate;
    private final String dlq;

    public OrderCreatedListener(PaymentService paymentService,
                                ObjectMapper objectMapper,
                                JmsTemplate jmsTemplate,
                                @Value("${app.queues.order-created-dlq}") String dlq) {
        this.paymentService = paymentService;
        this.objectMapper = objectMapper;
        this.jmsTemplate = jmsTemplate;
        this.dlq = dlq;
    }

    @JmsListener(destination = "${app.queues.order-created}")
    public void onOrderCreated(String body) {
        OrderCreatedEvent event;
        try {
            event = objectMapper.readValue(body, OrderCreatedEvent.class);
        } catch (JsonProcessingException e) {
            parkPoisonMessage(body, "Malformed JSON: " + e.getOriginalMessage());
            return;
        }
        if (isBlank(event.eventId()) || isBlank(event.orderId())) {
            parkPoisonMessage(body, "Missing eventId or orderId");
            return;
        }
        paymentService.process(event);
    }

    private void parkPoisonMessage(String body, String reason) {
        log.error("Poison OrderCreated message moved to {}: {}", dlq, reason);
        jmsTemplate.send(dlq, session -> {
            var message = session.createTextMessage(body);
            message.setStringProperty("dlqReason", reason);
            message.setStringProperty("originalQueue", "order.created");
            return message;
        });
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
