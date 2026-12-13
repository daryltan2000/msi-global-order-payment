package com.msi.payment.processor;

import com.msi.payment.event.OrderCreatedEvent;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Deterministic fake gateway so every failure path can be demonstrated on demand. */
@Component
public class MockPaymentProcessor implements PaymentProcessor {

    private final Set<String> supportedCurrencies;
    private final BigDecimal maxAmount;
    private final long declinedCustomerId;
    private final long timeoutCustomerId;
    private final long flakyCustomerId;
    private final int flakyFailures;
    private final Map<String, AtomicInteger> flakyAttempts = new ConcurrentHashMap<>();

    public MockPaymentProcessor(
            @Value("${app.payment.supported-currencies}") String supportedCurrencies,
            @Value("${app.payment.max-amount}") BigDecimal maxAmount,
            @Value("${app.payment.declined-customer-id}") long declinedCustomerId,
            @Value("${app.payment.timeout-customer-id}") long timeoutCustomerId,
            @Value("${app.payment.flaky-customer-id}") long flakyCustomerId,
            @Value("${app.payment.flaky-failures}") int flakyFailures) {
        this.supportedCurrencies = Arrays.stream(supportedCurrencies.split(","))
                .map(String::trim).collect(Collectors.toSet());
        this.maxAmount = maxAmount;
        this.declinedCustomerId = declinedCustomerId;
        this.timeoutCustomerId = timeoutCustomerId;
        this.flakyCustomerId = flakyCustomerId;
        this.flakyFailures = flakyFailures;
    }

    @Override
    public PaymentOutcome process(OrderCreatedEvent order) {
        // Permanent business validation: never retried.
        if (order.customerId() == null) {
            return PaymentOutcome.decline("INVALID_CUSTOMER");
        }
        if (order.amount() == null || order.amount().signum() <= 0) {
            return PaymentOutcome.decline("INVALID_AMOUNT");
        }
        if (order.currency() == null || !supportedCurrencies.contains(order.currency())) {
            return PaymentOutcome.decline("UNSUPPORTED_CURRENCY");
        }
        if (order.amount().compareTo(maxAmount) > 0) {
            return PaymentOutcome.decline("AMOUNT_LIMIT_EXCEEDED");
        }
        if (order.customerId() == declinedCustomerId) {
            return PaymentOutcome.decline("INSUFFICIENT_FUNDS");
        }

        // Simulated transient gateway problems: retried by the broker.
        if (order.customerId() == timeoutCustomerId) {
            throw new TransientPaymentException("Payment gateway timeout (simulated)");
        }
        if (order.customerId() == flakyCustomerId) {
            int attempt = flakyAttempts.computeIfAbsent(order.orderId(), k -> new AtomicInteger()).incrementAndGet();
            if (attempt <= flakyFailures) {
                throw new TransientPaymentException(
                        "Payment gateway 503 (simulated), attempt " + attempt + " of " + flakyFailures);
            }
        }
        return PaymentOutcome.approve();
    }
}
