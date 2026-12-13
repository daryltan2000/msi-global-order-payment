package com.msi.payment.processor;

/** Definitive result of a payment attempt. Transient problems are exceptions, not outcomes. */
public record PaymentOutcome(boolean approved, String reason) {

    public static PaymentOutcome approve() {
        return new PaymentOutcome(true, null);
    }

    public static PaymentOutcome decline(String reason) {
        return new PaymentOutcome(false, reason);
    }
}
