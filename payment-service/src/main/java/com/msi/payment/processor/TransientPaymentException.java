package com.msi.payment.processor;

/**
 * Temporary problem (timeout, 503, network). Propagating it rolls back the DB transaction
 * and the JMS session so the broker redelivers the message according to the redelivery policy.
 */
public class TransientPaymentException extends RuntimeException {

    public TransientPaymentException(String message) {
        super(message);
    }
}
