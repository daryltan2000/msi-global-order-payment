package com.msi.order.service;

import com.msi.order.domain.OrderRepository;
import com.msi.order.domain.OrderStatus;
import com.msi.order.domain.OutboxEvent;
import com.msi.order.domain.OutboxEventRepository;
import com.msi.order.domain.OutboxStatus;
import com.msi.order.event.OrderCreatedEvent;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Short DB transactions used by the publisher; the broker call itself happens outside them. */
@Service
public class OutboxService {

    private final OutboxEventRepository outboxRepository;
    private final OrderRepository orderRepository;

    public OutboxService(OutboxEventRepository outboxRepository, OrderRepository orderRepository) {
        this.outboxRepository = outboxRepository;
        this.orderRepository = orderRepository;
    }

    @Transactional(readOnly = true)
    public List<OutboxEvent> fetchPending(int batchSize) {
        return outboxRepository.findByStatusOrderByIdAsc(OutboxStatus.NEW, PageRequest.of(0, batchSize));
    }

    /**
     * Re-check just before sending. Narrows (does not close) the cancel-vs-publish race:
     * if cancel already marked the row SKIPPED or the order CANCELLED, we do not publish.
     */
    @Transactional
    public boolean stillPublishable(Long outboxId) {
        OutboxEvent event = outboxRepository.findById(outboxId).orElse(null);
        if (event == null || event.getStatus() != OutboxStatus.NEW) {
            return false;
        }
        return orderRepository.findByOrderId(event.getAggregateId())
                .map(order -> {
                    if (order.getStatus() == OrderStatus.CANCELLED) {
                        event.markSkipped();
                        return false;
                    }
                    return true;
                })
                .orElse(false);
    }

    @Transactional
    public void markSent(Long outboxId) {
        OutboxEvent event = outboxRepository.findById(outboxId).orElseThrow();
        if (event.getStatus() != OutboxStatus.NEW) {
            return; // e.g. order was cancelled meanwhile
        }
        event.markSent();
        if (OrderCreatedEvent.TYPE.equals(event.getEventType())) {
            orderRepository.findByOrderId(event.getAggregateId())
                    .filter(o -> o.getStatus() == OrderStatus.PENDING)
                    .ifPresent(o -> o.transitionTo(OrderStatus.PAYMENT_PROCESSING));
        }
    }

    @Transactional
    public void markFailedAttempt(Long outboxId, String error) {
        outboxRepository.findById(outboxId).ifPresent(e -> e.markFailedAttempt(error));
    }
}
