package com.msi.payment.processor;

import com.msi.payment.event.OrderCreatedEvent;

/**
 * Strategy pattern: the payment service depends on this abstraction, so the mocked gateway
 * can be swapped for a real one (Stripe, Adyen, ...) without touching the transaction logic.
 */
public interface PaymentProcessor {

    /**
     * @return approved or declined outcome (permanent business result)
     * @throws TransientPaymentException for retryable infrastructure failures
     */
    PaymentOutcome process(OrderCreatedEvent order);
}
