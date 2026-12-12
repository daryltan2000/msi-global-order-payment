package com.msi.order.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * State pattern: each status knows which statuses it may move to, so the
 * Order entity can enforce legal transitions without scattering if/else logic.
 */
public enum OrderStatus {
    PENDING,
    PAYMENT_PROCESSING,
    PAID,
    PAYMENT_FAILED,
    CANCELLED;

    public Set<OrderStatus> allowedTransitions() {
        return switch (this) {
            // PENDING may jump straight to PAID/PAYMENT_FAILED: the payment result can
            // arrive before the outbox publisher has flipped the order to PAYMENT_PROCESSING.
            case PENDING -> EnumSet.of(PAYMENT_PROCESSING, PAID, PAYMENT_FAILED, CANCELLED);
            case PAYMENT_PROCESSING -> EnumSet.of(PAID, PAYMENT_FAILED);
            case PAID, PAYMENT_FAILED, CANCELLED -> EnumSet.noneOf(OrderStatus.class);
        };
    }

    public boolean canTransitionTo(OrderStatus target) {
        return allowedTransitions().contains(target);
    }

    public boolean isTerminal() {
        return allowedTransitions().isEmpty();
    }
}
