package com.msi.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.msi.order.domain.OrderRepository;
import com.msi.order.domain.OrderStatus;
import com.msi.order.domain.ProcessedEventRepository;
import com.msi.order.messaging.OutboxPublisher;
import com.msi.order.service.OrderService;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/** Consumer side: payment results update the order, exactly once per eventId. */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentResultListenerTest extends EmbeddedBrokerSupport {

    @Autowired
    OrderService orderService;
    @Autowired
    OrderRepository orders;
    @Autowired
    ProcessedEventRepository processed;
    @Autowired
    OutboxPublisher publisher;
    @Autowired
    JmsTemplate jms;

    private static String event(String type, String orderId, String eventId) {
        return """
                {"eventId":"%s","eventType":"%s","orderId":"%s","customerId":1001,"amount":150.00,
                 "currency":"SGD","transactionId":"TXN-1","reason":null}""".formatted(eventId, type, orderId);
    }

    private OrderStatus statusOf(String orderId) {
        return orders.findByOrderId(orderId).orElseThrow().getStatus();
    }

    @Test
    void paymentCompletedMarksOrderPaid() {
        var order = orderService.createOrder(1001L, new BigDecimal("150.00"), "SGD");
        publisher.publishPending();

        send(jms, "payment.completed", event("PaymentCompleted", order.getOrderId(), "EVT-" + UUID.randomUUID()));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(statusOf(order.getOrderId())).isEqualTo(OrderStatus.PAID));
    }

    @Test
    void paymentFailedMarksOrderPaymentFailed() {
        var order = orderService.createOrder(1001L, new BigDecimal("150.00"), "SGD");

        send(jms, "payment.failed", event("PaymentFailed", order.getOrderId(), "EVT-" + UUID.randomUUID()));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(statusOf(order.getOrderId())).isEqualTo(OrderStatus.PAYMENT_FAILED));
    }

    @Test
    void duplicatePaymentResultIsAppliedOnce() {
        var order = orderService.createOrder(1001L, new BigDecimal("150.00"), "SGD");
        String eventId = "EVT-" + UUID.randomUUID();

        send(jms, "payment.completed", event("PaymentCompleted", order.getOrderId(), eventId));
        send(jms, "payment.completed", event("PaymentCompleted", order.getOrderId(), eventId));
        // a later, different event for the same order must not flip the final state
        String marker = "EVT-" + UUID.randomUUID();
        send(jms, "payment.completed", event("PaymentCompleted", order.getOrderId(), marker));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(processed.existsById(marker)).isTrue());
        assertThat(statusOf(order.getOrderId())).isEqualTo(OrderStatus.PAID);
        assertThat(processed.existsById(eventId)).isTrue();
    }

    @Test
    void paymentResultForCancelledOrderIsIgnored() {
        var order = orderService.createOrder(1001L, new BigDecimal("150.00"), "SGD");
        orderService.cancelOrder(order.getOrderId());
        String eventId = "EVT-" + UUID.randomUUID();

        send(jms, "payment.completed", event("PaymentCompleted", order.getOrderId(), eventId));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(processed.existsById(eventId)).isTrue());
        assertThat(statusOf(order.getOrderId())).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void malformedMessageEndsUpInDeadLetterQueueAfterRedeliveries() throws Exception {
        drain(jms, "DLQ.payment.completed");

        send(jms, "payment.completed", "this is not json");

        assertThat(receiveText(jms, "DLQ.payment.completed")).isEqualTo("this is not json");
    }
}
