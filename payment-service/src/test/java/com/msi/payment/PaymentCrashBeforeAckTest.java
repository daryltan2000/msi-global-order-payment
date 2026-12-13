package com.msi.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.msi.payment.domain.OutboxEventRepository;
import com.msi.payment.domain.PaymentStatus;
import com.msi.payment.domain.PaymentTransactionRepository;
import com.msi.payment.messaging.OrderCreatedListener;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * Required scenario: payment succeeds (DB committed), then the application "crashes" before the
 * JMS ACK. ActiveMQ redelivers; the payment must not happen twice.
 *
 * The crash is simulated by letting the real listener finish (so PaymentService has committed) and
 * then throwing, which rolls back the JMS session exactly like a missing ACK would.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentCrashBeforeAckTest extends EmbeddedBrokerSupport {

    @Autowired
    JmsTemplate jms;
    @Autowired
    PaymentTransactionRepository payments;
    @Autowired
    OutboxEventRepository outbox;
    @SpyBean
    OrderCreatedListener listener;

    @Test
    void redeliveryAfterCrashBeforeAckDoesNotChargeTwice() {
        String orderId = "ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        AtomicInteger deliveries = new AtomicInteger();
        doAnswer(invocation -> {
            invocation.callRealMethod();                 // DB transaction committed here
            if (deliveries.incrementAndGet() == 1) {
                throw new IllegalStateException("simulated crash before ACK");
            }
            return null;
        }).when(listener).onOrderCreated(anyString());

        send(jms, "order.created", PaymentFlowTest.orderCreated(orderId, 1001, "150.00", "SGD"));

        await().atMost(Duration.ofSeconds(15)).until(() -> deliveries.get() >= 2);
        verify(listener, times(2)).onOrderCreated(anyString());

        assertThat(payments.findAll().stream().filter(t -> t.getOrderId().equals(orderId))).hasSize(1);
        assertThat(payments.findByOrderId(orderId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(outbox.findByAggregateIdOrderByIdAsc(orderId)).hasSize(1);
    }
}
