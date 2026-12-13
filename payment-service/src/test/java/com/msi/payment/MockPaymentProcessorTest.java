package com.msi.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.msi.payment.event.OrderCreatedEvent;
import com.msi.payment.processor.MockPaymentProcessor;
import com.msi.payment.processor.TransientPaymentException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MockPaymentProcessorTest {

    private final MockPaymentProcessor processor =
            new MockPaymentProcessor("SGD,USD", new BigDecimal("10000"), 9999, 5555, 5556, 2);

    private static OrderCreatedEvent order(String id, long customer, String amount, String currency) {
        return new OrderCreatedEvent("EVT-" + id, "OrderCreated", id, customer, new BigDecimal(amount), currency);
    }

    @Test
    void approvesValidOrder() {
        assertThat(processor.process(order("O1", 1001, "150.00", "SGD")).approved()).isTrue();
    }

    @Test
    void businessValidationFailuresAreDeclinedNotRetried() {
        assertThat(processor.process(order("O2", 1001, "20000", "SGD")).reason()).isEqualTo("AMOUNT_LIMIT_EXCEEDED");
        assertThat(processor.process(order("O3", 1001, "10", "JPY")).reason()).isEqualTo("UNSUPPORTED_CURRENCY");
        assertThat(processor.process(order("O4", 1001, "0", "SGD")).reason()).isEqualTo("INVALID_AMOUNT");
        assertThat(processor.process(order("O5", 9999, "10", "SGD")).reason()).isEqualTo("INSUFFICIENT_FUNDS");
    }

    @Test
    void gatewayTimeoutIsTransient() {
        assertThatThrownBy(() -> processor.process(order("O6", 5555, "10", "SGD")))
                .isInstanceOf(TransientPaymentException.class);
    }

    @Test
    void flakyGatewaySucceedsAfterConfiguredFailures() {
        var o = order("O7", 5556, "10", "SGD");
        assertThatThrownBy(() -> processor.process(o)).isInstanceOf(TransientPaymentException.class);
        assertThatThrownBy(() -> processor.process(o)).isInstanceOf(TransientPaymentException.class);
        assertThat(processor.process(o).approved()).isTrue();
    }
}
