package com.msi.order.domain;

public class IllegalOrderStateException extends RuntimeException {

    public IllegalOrderStateException(String orderId, OrderStatus from, OrderStatus to) {
        super("Order %s cannot move from %s to %s".formatted(orderId, from, to));
    }
}
