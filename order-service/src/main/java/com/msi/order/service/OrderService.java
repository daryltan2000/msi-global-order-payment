package com.msi.order.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.msi.order.domain.IllegalOrderStateException;
import com.msi.order.domain.Order;
import com.msi.order.domain.OrderNotFoundException;
import com.msi.order.domain.OrderRepository;
import com.msi.order.domain.OrderStatus;
import com.msi.order.domain.OutboxEvent;
import com.msi.order.domain.OutboxEventRepository;
import com.msi.order.event.OrderCreatedEvent;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final String orderCreatedQueue;

    public OrderService(OrderRepository orderRepository,
                        OutboxEventRepository outboxRepository,
                        ObjectMapper objectMapper,
                        @Value("${app.queues.order-created}") String orderCreatedQueue) {
        this.orderRepository = orderRepository;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.orderCreatedQueue = orderCreatedQueue;
    }

    /**
     * ACID boundary: the order row and its outbox row are committed together or not at all.
     * Nothing is sent to the broker here, so a broker outage can never make this fail,
     * and a DB failure can never leave an event for an order that does not exist.
     */
    @Transactional
    public Order createOrder(Long customerId, BigDecimal amount, String currency) {
        Order order = orderRepository.save(Order.create(customerId, amount, currency));

        OrderCreatedEvent event = new OrderCreatedEvent(
                "EVT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(),
                OrderCreatedEvent.TYPE,
                order.getOrderId(),
                order.getCustomerId(),
                order.getAmount(),
                order.getCurrency());

        outboxRepository.save(OutboxEvent.create(
                event.eventId(), event.eventType(), order.getOrderId(), orderCreatedQueue, toJson(event)));
        return order;
    }

    @Transactional(readOnly = true)
    public Order getOrder(String orderId) {
        return orderRepository.findByOrderId(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    /**
     * Only PENDING orders can be cancelled (the order has not been handed to the payment
     * service yet). Unpublished outbox events for the order are skipped in the same transaction.
     */
    @Transactional
    public Order cancelOrder(String orderId) {
        Order order = getOrder(orderId);
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new IllegalOrderStateException(orderId, order.getStatus(), OrderStatus.CANCELLED);
        }
        order.transitionTo(OrderStatus.CANCELLED);
        outboxRepository.skipPendingForAggregate(orderId);
        return order;
    }

    private String toJson(Object event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise event", e);
        }
    }
}
