package com.msi.payment.web;

import com.msi.payment.domain.PaymentTransaction;
import com.msi.payment.service.PaymentService;
import java.math.BigDecimal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only endpoint, handy for diagnosing a payment by order id. */
@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    public record PaymentView(String transactionId, String orderId, String status, BigDecimal amount,
                              String currency, String failureReason) {
        static PaymentView from(PaymentTransaction t) {
            return new PaymentView(t.getTransactionId(), t.getOrderId(), t.getStatus().name(),
                    t.getAmount(), t.getCurrency(), t.getFailureReason());
        }
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<PaymentView> byOrder(@PathVariable String orderId) {
        return paymentService.findByOrderId(orderId)
                .map(PaymentView::from)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
