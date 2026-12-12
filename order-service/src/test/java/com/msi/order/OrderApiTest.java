package com.msi.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.msi.order.domain.OrderRepository;
import com.msi.order.domain.OutboxEvent;
import com.msi.order.domain.OutboxEventRepository;
import com.msi.order.domain.OutboxStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OrderApiTest extends EmbeddedBrokerSupport {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    OrderRepository orders;
    @Autowired
    OutboxEventRepository outbox;

    private static final String VALID = """
            {"customerId": 1001, "amount": 150.00, "currency": "SGD"}""";

    private String createOrder() throws Exception {
        String body = mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("orderId").asText();
    }

    @Test
    void createOrderReturns201AndPersistsOrderAndOutboxEventTogether() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/orders/ORD-")))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.customerId").value(1001))
                .andExpect(jsonPath("$.currency").value("SGD"));

        var event = outbox.findAll().stream().filter(e -> e.getStatus() == OutboxStatus.NEW).findFirst().orElseThrow();
        assertThat(event.getEventType()).isEqualTo("OrderCreated");
        assertThat(event.getDestination()).isEqualTo("order.created");
        assertThat(event.getEventId()).startsWith("EVT-");
        assertThat(orders.findByOrderId(event.getAggregateId())).isPresent();
        assertThat(event.getPayload()).contains("\"orderId\":\"" + event.getAggregateId() + "\"", "\"eventId\"");
    }

    @Test
    void invalidRequestIsRejectedWith400AndNothingIsStored() throws Exception {
        long ordersBefore = orders.count();
        long outboxBefore = outbox.count();

        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\": 1, \"amount\": -5, \"currency\": \"sgd\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        assertThat(orders.count()).isEqualTo(ordersBefore);
        assertThat(outbox.count()).isEqualTo(outboxBefore);
    }

    @Test
    void getAndStatusEndpoints() throws Exception {
        String id = createOrder();

        mvc.perform(get("/api/orders/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(id))
                .andExpect(jsonPath("$.amount").value(150.00));
        mvc.perform(get("/api/orders/{id}/status", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void unknownOrderReturns404() throws Exception {
        mvc.perform(get("/api/orders/ORD-DOESNOTEXIST")).andExpect(status().isNotFound());
        mvc.perform(get("/api/orders/ORD-DOESNOTEXIST/status")).andExpect(status().isNotFound());
        mvc.perform(post("/api/orders/ORD-DOESNOTEXIST/cancel")).andExpect(status().isNotFound());
    }

    @Test
    void cancelPendingOrderSkipsItsUnpublishedOutboxEvent() throws Exception {
        String id = createOrder();

        mvc.perform(post("/api/orders/{id}/cancel", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(outbox.findByAggregateIdOrderByIdAsc(id))
                .extracting(OutboxEvent::getStatus).containsExactly(OutboxStatus.SKIPPED);
    }

    @Test
    void cancellingTwiceReturns409() throws Exception {
        String id = createOrder();
        mvc.perform(post("/api/orders/{id}/cancel", id)).andExpect(status().isOk());

        mvc.perform(post("/api/orders/{id}/cancel", id)).andExpect(status().isConflict());
    }
}
