package com.msi.payment.event;

import java.math.BigDecimal;

/** PaymentCompleted or PaymentFailed. */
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
