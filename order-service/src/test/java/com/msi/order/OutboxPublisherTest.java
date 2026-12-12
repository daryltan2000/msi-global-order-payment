package com.msi.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.msi.order.domain.OrderRepository;
import com.msi.order.domain.OrderStatus;
import com.msi.order.domain.OutboxEventRepository;
import com.msi.order.domain.OutboxStatus;
import com.msi.order.messaging.OutboxPublisher;
import com.msi.order.service.OrderService;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jms.UncategorizedJmsException;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.jms.core.MessageCreator;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/** Producer side of the ActiveMQ contract plus the "broker is down" behaviour. */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxPublisherTest extends EmbeddedBrokerSupport {

    @Autowired
    OrderService orderService;
    @Autowired
    OrderRepository orders;
    @Autowired
    OutboxEventRepository outbox;
    @Autowired
    OutboxPublisher publisher;
    @SpyBean
    JmsTemplate jms;

    @BeforeEach
    void clean() {
        reset(jms);
        drain(jms, "order.created");
    }

    @Test
    void publishesOrderCreatedEventToActiveMqAndMarksOrderProcessing() throws Exception {
        var order = orderService.createOrder(1001L, new BigDecimal("150.00"), "SGD");

        assertThat(publisher.publishPending()).isEqualTo(1);

        String body = receiveText(jms, "order.created");
        assertThat(body).contains("\"eventType\":\"OrderCreated\"", "\"orderId\":\"" + order.getOrderId() + "\"",
                "\"customerId\":1001", "\"currency\":\"SGD\"", "\"eventId\":\"EVT-");
        assertThat(orders.findByOrderId(order.getOrderId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.PAYMENT_PROCESSING);
        assertThat(outbox.findByAggregateIdOrderByIdAsc(order.getOrderId()).get(0).getStatus())
                .isEqualTo(OutboxStatus.SENT);
    }

    @Test
    void cancelledOrderIsNotPublished() throws Exception {
        var order = orderService.createOrder(1001L, new BigDecimal("20.00"), "SGD");
        orderService.cancelOrder(order.getOrderId());

        assertThat(publisher.publishPending()).isZero();
        assertThat(receiveText(jms, "order.created")).isNull();
        assertThat(outbox.findByAggregateIdOrderByIdAsc(order.getOrderId()).get(0).getStatus())
                .isEqualTo(OutboxStatus.SKIPPED);
        assertThat(orders.findByOrderId(order.getOrderId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void committedEventSurvivesBrokerOutageAndIsPublishedLater() throws Exception {
        var order = orderService.createOrder(1001L, new BigDecimal("20.00"), "SGD");
        doThrow(new UncategorizedJmsException("broker down")).when(jms).send(anyString(), any(MessageCreator.class));

        assertThat(publisher.publishPending()).isZero();

        var stuck = outbox.findByAggregateIdOrderByIdAsc(order.getOrderId()).get(0);
        assertThat(stuck.getStatus()).isEqualTo(OutboxStatus.NEW);
        assertThat(stuck.getAttempts()).isEqualTo(1);
        assertThat(stuck.getLastError()).contains("broker down");
        assertThat(orders.findByOrderId(order.getOrderId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING);

        // broker recovers
        reset(jms);
        assertThat(publisher.publishPending()).isEqualTo(1);
        assertThat(receiveText(jms, "order.created")).contains(order.getOrderId());
        assertThat(outbox.findByAggregateIdOrderByIdAsc(order.getOrderId()).get(0).getStatus())
                .isEqualTo(OutboxStatus.SENT);
    }

    private static <T> T any(Class<T> type) {
        return org.mockito.ArgumentMatchers.any(type);
    }
}
