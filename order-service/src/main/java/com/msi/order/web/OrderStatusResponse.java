package com.msi.order.web;

import com.msi.order.domain.OrderStatus;

public record OrderStatusResponse(String orderId, OrderStatus status) {
}
