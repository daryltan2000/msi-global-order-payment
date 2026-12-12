package com.msi.order.event;

import java.math.BigDecimal;

public record OrderCreatedEvent(
        String eventId,
        String eventType,
        String orderId,
        Long customerId,
        BigDecimal amount,
        String currency) {

    public static final String TYPE = "OrderCreated";
}
