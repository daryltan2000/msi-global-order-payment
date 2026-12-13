package com.msi.order.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.msi.order.domain.Order;
import com.msi.order.domain.OrderRepository;
import com.msi.order.domain.OrderStatus;
import com.msi.order.domain.ProcessedEvent;
import com.msi.order.domain.ProcessedEventRepository;
import com.msi.order.event.PaymentResultEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies PaymentCompleted / PaymentFailed to the order. Idempotent on eventId:
 * the processed_events insert and the order update commit atomically.
 */
@Service
public class PaymentResultHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentResultHandler.class);

    private final OrderRepository orderRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final ObjectMapper objectMapper;

    public PaymentResultHandler(OrderRepository orderRepository,
                                ProcessedEventRepository processedEventRepository,
                                ObjectMapper objectMapper) {
        this.orderRepository = orderRepository;
        this.processedEventRepository = processedEventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void handle(String body) {
        PaymentResultEvent event = parse(body);

        if (processedEventRepository.existsById(event.eventId())) {
            log.info("Duplicate {} {} ignored", event.eventType(), event.eventId());
            return;
        }
        processedEventRepository.save(new ProcessedEvent(event.eventId()));

        Order order = orderRepository.findByOrderId(event.orderId()).orElse(null);
        if (order == null) {
            log.warn("{} {} refers to unknown order {}; ignored", event.eventType(), event.eventId(), event.orderId());
            return;
        }

        OrderStatus target = switch (event.eventType()) {
            case PaymentResultEvent.COMPLETED -> OrderStatus.PAID;
            case PaymentResultEvent.FAILED -> OrderStatus.PAYMENT_FAILED;
            default -> throw new IllegalArgumentException("Unsupported event type " + event.eventType());
        };

        if (!order.getStatus().canTransitionTo(target)) {
            // e.g. order was cancelled while the payment was in flight; needs manual compensation.
            log.warn("Order {} is {} - cannot apply {}; ignored", order.getOrderId(), order.getStatus(), event.eventType());
            return;
        }
        order.transitionTo(target);
        log.info("Order {} -> {} (event {})", order.getOrderId(), target, event.eventId());
    }

    private PaymentResultEvent parse(String body) {
        try {
            PaymentResultEvent event = objectMapper.readValue(body, PaymentResultEvent.class);
            if (event.eventId() == null || event.orderId() == null || event.eventType() == null) {
                throw new IllegalArgumentException("Payment result is missing eventId/orderId/eventType");
            }
            return event;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed payment result: " + e.getOriginalMessage(), e);
        }
    }
}
