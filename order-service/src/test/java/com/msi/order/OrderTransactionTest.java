package com.msi.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.msi.order.domain.OrderRepository;
import com.msi.order.domain.OutboxEvent;
import com.msi.order.domain.OutboxEventRepository;
import com.msi.order.service.OrderService;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/** ACID: if the outbox insert fails, the order insert must be rolled back too. */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OrderTransactionTest extends EmbeddedBrokerSupport {

    @Autowired
    OrderService orderService;
    @Autowired
    OrderRepository orders;
    @SpyBean
    OutboxEventRepository outbox;

    @Test
    void failureWhileWritingOutboxRollsBackTheOrder() {
        long ordersBefore = orders.count();
        long outboxBefore = outbox.count();
        doThrow(new IllegalStateException("simulated DB failure")).when(outbox).save(any(OutboxEvent.class));

        assertThatThrownBy(() -> orderService.createOrder(1001L, new BigDecimal("10.00"), "SGD"))
                .isInstanceOf(IllegalStateException.class);

        reset(outbox);
        assertThat(orders.count()).isEqualTo(ordersBefore);
        assertThat(outbox.count()).isEqualTo(outboxBefore);
    }

    @Test
    void successfulCreateCommitsBothRows() {
        long before = orders.count();

        var order = orderService.createOrder(1001L, new BigDecimal("10.00"), "SGD");

        assertThat(orders.count()).isEqualTo(before + 1);
        assertThat(outbox.findByAggregateIdOrderByIdAsc(order.getOrderId())).hasSize(1);
    }
}
