package com.msi.order.messaging;

import com.msi.order.service.PaymentResultHandler;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.stereotype.Component;

/**
 * Sessions are transacted: an exception rolls the message back for redelivery, and after the
 * configured number of attempts the broker moves it to DLQ.&lt;queue&gt;.
 */
@Component
public class PaymentResultListener {

    private final PaymentResultHandler handler;

    public PaymentResultListener(PaymentResultHandler handler) {
        this.handler = handler;
    }

    @JmsListener(destination = "${app.queues.payment-completed}")
    public void onPaymentCompleted(String body) {
        handler.handle(body);
    }

    @JmsListener(destination = "${app.queues.payment-failed}")
    public void onPaymentFailed(String body) {
        handler.handle(body);
    }
}
