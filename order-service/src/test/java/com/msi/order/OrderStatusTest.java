package com.msi.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.msi.order.domain.IllegalOrderStateException;
import com.msi.order.domain.Order;
import com.msi.order.domain.OrderStatus;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class OrderStatusTest {

    @Test
    void newOrderIsPendingWithGeneratedId() {
        Order order = Order.create(1001L, new BigDecimal("150.00"), "SGD");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getOrderId()).startsWith("ORD-");
    }

    @Test
    void happyPathTransitionsAreAllowed() {
        Order order = Order.create(1L, BigDecimal.TEN, "SGD");
        order.transitionTo(OrderStatus.PAYMENT_PROCESSING);
        order.transitionTo(OrderStatus.PAID);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void paymentResultMayArriveBeforeProcessingStatusIsSet() {
        Order order = Order.create(1L, BigDecimal.TEN, "SGD");
        order.transitionTo(OrderStatus.PAYMENT_FAILED);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYMENT_FAILED);
    }

    @Test
    void terminalStatesCannotChange() {
        for (OrderStatus terminal : new OrderStatus[]{OrderStatus.PAID, OrderStatus.PAYMENT_FAILED, OrderStatus.CANCELLED}) {
            assertThat(terminal.isTerminal()).isTrue();
            assertThat(terminal.canTransitionTo(OrderStatus.PENDING)).isFalse();
        }
    }

    @Test
    void processingOrderCannotBeCancelled() {
        Order order = Order.create(1L, BigDecimal.TEN, "SGD");
        order.transitionTo(OrderStatus.PAYMENT_PROCESSING);
        assertThatThrownBy(() -> order.transitionTo(OrderStatus.CANCELLED))
                .isInstanceOf(IllegalOrderStateException.class);
    }
}
