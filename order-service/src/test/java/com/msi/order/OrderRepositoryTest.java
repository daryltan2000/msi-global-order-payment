package com.msi.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.msi.order.domain.Order;
import com.msi.order.domain.OrderRepository;
import com.msi.order.domain.OutboxEvent;
import com.msi.order.domain.OutboxEventRepository;
import com.msi.order.domain.OutboxStatus;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

/** Runs the real Flyway migration against H2 (MySQL mode). */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class OrderRepositoryTest {

    @Autowired
    OrderRepository orders;
    @Autowired
    OutboxEventRepository outbox;

    @Test
    void savesAndFindsByBusinessId() {
        Order saved = orders.saveAndFlush(Order.create(1001L, new BigDecimal("150.00"), "SGD"));

        Order found = orders.findByOrderId(saved.getOrderId()).orElseThrow();
        assertThat(found.getAmount()).isEqualByComparingTo("150.00");
        assertThat(found.getCreatedAt()).isNotNull();
    }

    @Test
    void outboxEventIdMustBeUnique() {
        outbox.saveAndFlush(OutboxEvent.create("EVT-1", "OrderCreated", "ORD-1", "order.created", "{}"));

        assertThatThrownBy(() ->
                outbox.saveAndFlush(OutboxEvent.create("EVT-1", "OrderCreated", "ORD-2", "order.created", "{}")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void pendingOutboxEventsAreReturnedOldestFirst() {
        outbox.save(OutboxEvent.create("EVT-A", "OrderCreated", "ORD-A", "order.created", "{}"));
        outbox.save(OutboxEvent.create("EVT-B", "OrderCreated", "ORD-B", "order.created", "{}"));
        OutboxEvent sent = outbox.save(OutboxEvent.create("EVT-C", "OrderCreated", "ORD-C", "order.created", "{}"));
        sent.markSent();
        outbox.flush();

        var pending = outbox.findByStatusOrderByIdAsc(OutboxStatus.NEW, PageRequest.of(0, 10));

        assertThat(pending).extracting(OutboxEvent::getEventId).containsExactly("EVT-A", "EVT-B");
    }
}
