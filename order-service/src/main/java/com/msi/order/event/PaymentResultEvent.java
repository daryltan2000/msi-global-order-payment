package com.msi.order.event;

import java.math.BigDecimal;

/** Shape shared by PaymentCompleted and PaymentFailed. */
public record PaymentResultEvent(
        String eventId,
        String eventType,
        String orderId,
        Long customerId,
        BigDecimal amount,
        String currency,
        String transactionId,
        String reason) {

    public static final String COMPLETED = "PaymentCompleted";
    public static final String FAILED = "PaymentFailed";
}
