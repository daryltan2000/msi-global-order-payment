package com.msi.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.msi.payment.domain.OutboxEventRepository;
import com.msi.payment.domain.PaymentStatus;
import com.msi.payment.domain.PaymentTransactionRepository;
import com.msi.payment.messaging.OutboxPublisher;
import jakarta.jms.Message;
import jakarta.jms.TextMessage;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/** ActiveMQ producer/consumer behaviour of the payment service, end to end (embedded broker + H2). */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentFlowTest extends EmbeddedBrokerSupport {

    @Autowired
    JmsTemplate jms;
    @Autowired
    PaymentTransactionRepository payments;
    @Autowired
    OutboxEventRepository outbox;
    @Autowired
    OutboxPublisher publisher;

    @BeforeEach
    void clean() {
        drain(jms, "payment.completed");
        drain(jms, "payment.failed");
        drain(jms, "DLQ.order.created");
    }

    static String orderCreated(String orderId, long customerId, String amount, String currency) {
        return """
                {"eventId":"EVT-%s","eventType":"OrderCreated","orderId":"%s","customerId":%d,
                 "amount":%s,"currency":"%s"}""".formatted(UUID.randomUUID(), orderId, customerId, amount, currency);
    }

    static String newOrderId() {
        return "ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private void awaitPayment(String orderId) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(payments.existsByOrderId(orderId)).isTrue());
    }

    @Test
    void orderCreatedIsConsumedAndPaymentCompletedIsPublished() throws Exception {
        String orderId = newOrderId();

        send(jms, "order.created", orderCreated(orderId, 1001, "150.00", "SGD"));

        awaitPayment(orderId);
        var tx = payments.findByOrderId(orderId).orElseThrow();
        assertThat(tx.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(tx.getAmount()).isEqualByComparingTo("150.00");

        assertThat(publisher.publishPending()).isEqualTo(1);
        String result = receiveText(jms, "payment.completed");
        assertThat(result).contains("\"eventType\":\"PaymentCompleted\"", "\"orderId\":\"" + orderId + "\"",
                "\"transactionId\":\"" + tx.getTransactionId() + "\"", "\"eventId\":\"EVT-");
    }

    @Test
    void sameOrderCreatedSentTwiceCreatesExactlyOnePaymentTransaction() throws Exception {
        String orderId = newOrderId();
        String message = orderCreated(orderId, 1001, "150.00", "SGD");

        send(jms, "order.created", message);
        send(jms, "order.created", message);
        // sentinel processed after the duplicates (single consumer, FIFO)
        String sentinelOrder = newOrderId();
        send(jms, "order.created", orderCreated(sentinelOrder, 1002, "10.00", "SGD"));
        awaitPayment(sentinelOrder);

        assertThat(payments.findAll().stream().filter(t -> t.getOrderId().equals(orderId))).hasSize(1);
        assertThat(outbox.findByAggregateIdOrderByIdAsc(orderId)).hasSize(1);

        publisher.publishPending();
        int completedForOrder = 0;
        String body;
        while ((body = receiveText(jms, "payment.completed")) != null) {
            if (body.contains(orderId)) {
                completedForOrder++;
            }
        }
        assertThat(completedForOrder).isEqualTo(1);
    }

    @Test
    void businessValidationFailureProducesPaymentFailedAndIsNotRetried() throws Exception {
        String orderId = newOrderId();

        send(jms, "order.created", orderCreated(orderId, 1001, "99999.00", "SGD"));

        awaitPayment(orderId);
        var tx = payments.findByOrderId(orderId).orElseThrow();
        assertThat(tx.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(tx.getFailureReason()).isEqualTo("AMOUNT_LIMIT_EXCEEDED");

        publisher.publishPending();
        assertThat(receiveText(jms, "payment.failed")).contains("\"eventType\":\"PaymentFailed\"", orderId,
                "AMOUNT_LIMIT_EXCEEDED");
        // permanent failures are acknowledged, so nothing lands in the DLQ
        assertThat(receiveText(jms, "DLQ.order.created")).isNull();
    }

    @Test
    void transientGatewayFailureIsRetriedUntilItSucceeds() {
        String orderId = newOrderId();

        // customer 5556: gateway fails twice, then works (2 redeliveries are allowed in the test profile)
        send(jms, "order.created", orderCreated(orderId, 5556, "20.00", "SGD"));

        awaitPayment(orderId);
        assertThat(payments.findByOrderId(orderId).orElseThrow().getStatus()).isEqualTo(PaymentStatus.COMPLETED);
    }

    @Test
    void messageThatKeepsFailingMovesToDeadLetterQueueWithoutAPayment() throws Exception {
        String orderId = newOrderId();
        String message = orderCreated(orderId, 5555, "20.00", "SGD"); // gateway always times out

        send(jms, "order.created", message);

        Message dead = jms.receive("DLQ.order.created");
        assertThat(dead).isNotNull();
        assertThat(((TextMessage) dead).getText()).contains(orderId);
        assertThat(payments.existsByOrderId(orderId)).isFalse();
        assertThat(outbox.findByAggregateIdOrderByIdAsc(orderId)).isEmpty();
    }

    @Test
    void unparseableMessageIsParkedInDlqImmediately() throws Exception {
        send(jms, "order.created", "{ this is not json");

        Message dead = jms.receive("DLQ.order.created");
        assertThat(dead).isNotNull();
        assertThat(dead.getStringProperty("dlqReason")).startsWith("Malformed JSON");
    }

    @Test
    void replayingADeadLetteredMessageIsSafeOnceTheCauseIsFixed() throws Exception {
        // A transient problem exhausted its retries (DLQ). After the fix, replay = move it back.
        String orderId = newOrderId();
        send(jms, "order.created", orderCreated(orderId, 1001, "30.00", "SGD"));
        awaitPayment(orderId);
        publisher.publishPending();

        // operator replays the very same message from the DLQ although payment already exists
        send(jms, "order.created", orderCreated(orderId, 1001, "30.00", "SGD"));
        String sentinel = newOrderId();
        send(jms, "order.created", orderCreated(sentinel, 1001, "1.00", "SGD"));
        awaitPayment(sentinel);

        assertThat(payments.findAll().stream().filter(t -> t.getOrderId().equals(orderId))).hasSize(1);
    }
}
