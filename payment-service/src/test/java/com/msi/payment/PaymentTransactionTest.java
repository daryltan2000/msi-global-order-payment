package com.msi.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.msi.payment.domain.OutboxEvent;
import com.msi.payment.domain.OutboxEventRepository;
import com.msi.payment.domain.PaymentTransactionRepository;
import com.msi.payment.event.OrderCreatedEvent;
import com.msi.payment.service.PaymentService;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/** ACID + idempotency at the service layer (no broker traffic involved). */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentTransactionTest extends EmbeddedBrokerSupport {

    @Autowired
    PaymentService service;
    @Autowired
    PaymentTransactionRepository payments;
    @SpyBean
    OutboxEventRepository outbox;

    private static OrderCreatedEvent order(String orderId) {
        return new OrderCreatedEvent("EVT-" + orderId, "OrderCreated", orderId, 1001L, new BigDecimal("150.00"), "SGD");
    }

    @Test
    void paymentAndOutboxEventAreCommittedTogether() {
        var tx = service.process(order("ORD-T1"));

        assertThat(payments.findByOrderId("ORD-T1")).isPresent();
        assertThat(outbox.findByAggregateIdOrderByIdAsc("ORD-T1")).hasSize(1)
                .first().extracting(OutboxEvent::getEventType).isEqualTo("PaymentCompleted");
        assertThat(tx.getTransactionId()).startsWith("TXN-");
    }

    @Test
    void failureWritingOutboxRollsBackThePaymentRow() {
        doThrow(new IllegalStateException("simulated DB failure")).when(outbox).save(any(OutboxEvent.class));

        assertThatThrownBy(() -> service.process(order("ORD-T2"))).isInstanceOf(IllegalStateException.class);

        reset(outbox);
        assertThat(payments.existsByOrderId("ORD-T2")).isFalse();
    }

    @Test
    void processingTheSameOrderTwiceReturnsTheSameTransaction() {
        var first = service.process(order("ORD-T3"));
        var second = service.process(order("ORD-T3"));

        assertThat(second.getTransactionId()).isEqualTo(first.getTransactionId());
        assertThat(payments.findAll().stream().filter(t -> t.getOrderId().equals("ORD-T3"))).hasSize(1);
        assertThat(outbox.findByAggregateIdOrderByIdAsc("ORD-T3")).hasSize(1);
    }
}
