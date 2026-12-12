package com.msi.order.web;

import com.msi.order.domain.Order;
import com.msi.order.domain.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;

public record OrderResponse(
        String orderId,
        Long customerId,
        BigDecimal amount,
        String currency,
        OrderStatus status,
        Instant createdAt,
        Instant updatedAt) {

    public static OrderResponse from(Order o) {
        return new OrderResponse(o.getOrderId(), o.getCustomerId(), o.getAmount(), o.getCurrency(),
                o.getStatus(), o.getCreatedAt(), o.getUpdatedAt());
    }
}
