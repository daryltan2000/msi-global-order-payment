package com.msi.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.msi.payment.domain.OutboxEvent;
import com.msi.payment.domain.OutboxEventRepository;
import com.msi.payment.domain.PaymentStatus;
import com.msi.payment.domain.PaymentTransaction;
import com.msi.payment.domain.PaymentTransactionRepository;
import com.msi.payment.event.OrderCreatedEvent;
import com.msi.payment.event.PaymentResultEvent;
import com.msi.payment.processor.PaymentOutcome;
import com.msi.payment.processor.PaymentProcessor;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentTransactionRepository transactionRepository;
    private final OutboxEventRepository outboxRepository;
    private final PaymentProcessor processor;
    private final ObjectMapper objectMapper;
    private final String completedQueue;
    private final String failedQueue;

    public PaymentService(PaymentTransactionRepository transactionRepository,
                          OutboxEventRepository outboxRepository,
                          PaymentProcessor processor,
                          ObjectMapper objectMapper,
                          @Value("${app.queues.payment-completed}") String completedQueue,
                          @Value("${app.queues.payment-failed}") String failedQueue) {
        this.transactionRepository = transactionRepository;
        this.outboxRepository = outboxRepository;
        this.processor = processor;
        this.objectMapper = objectMapper;
        this.completedQueue = completedQueue;
        this.failedQueue = failedQueue;
    }

    /**
     * Idempotent: the payment row and the result event commit together. If the same order is
     * delivered again (crash before ACK, duplicate publish, DLQ replay) the existing row is
     * found and nothing is charged or published twice.
     *
     * A {@link com.msi.payment.processor.TransientPaymentException} propagates, rolling back
     * everything so the broker can redeliver.
     *
     * @return the stored transaction (new or pre-existing)
     */
    @Transactional
    public PaymentTransaction process(OrderCreatedEvent order) {
        var existing = transactionRepository.findByOrderId(order.orderId());
        if (existing.isPresent()) {
            log.info("Duplicate OrderCreated {} for order {} ignored - transaction {} already {}",
                    order.eventId(), order.orderId(), existing.get().getTransactionId(), existing.get().getStatus());
            return existing.get();
        }

        PaymentOutcome outcome = processor.process(order);
        PaymentStatus status = outcome.approved() ? PaymentStatus.COMPLETED : PaymentStatus.FAILED;

        PaymentTransaction tx = transactionRepository.save(PaymentTransaction.of(
                order.orderId(), order.customerId(), order.amount(), order.currency(), status, outcome.reason()));

        PaymentResultEvent result = new PaymentResultEvent(
                "EVT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(),
                outcome.approved() ? PaymentResultEvent.COMPLETED : PaymentResultEvent.FAILED,
                order.orderId(), order.customerId(), order.amount(), order.currency(),
                tx.getTransactionId(), outcome.reason());

        outboxRepository.save(OutboxEvent.create(
                result.eventId(), result.eventType(), order.orderId(),
                outcome.approved() ? completedQueue : failedQueue, toJson(result)));

        log.info("Order {} payment {} (transaction {}, reason {})",
                order.orderId(), status, tx.getTransactionId(), outcome.reason());
        return tx;
    }

    @Transactional(readOnly = true)
    public java.util.Optional<PaymentTransaction> findByOrderId(String orderId) {
        return transactionRepository.findByOrderId(orderId);
    }

    private String toJson(Object event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise event", e);
        }
    }
}
