CREATE TABLE orders (
    id          BIGINT         NOT NULL AUTO_INCREMENT,
    order_id    VARCHAR(40)    NOT NULL,
    customer_id BIGINT         NOT NULL,
    amount      DECIMAL(19, 2) NOT NULL,
    currency    VARCHAR(3)     NOT NULL,
    status      VARCHAR(30)    NOT NULL,
    version     BIGINT         NOT NULL DEFAULT 0,
    created_at  TIMESTAMP(6)   NOT NULL,
    updated_at  TIMESTAMP(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_orders_order_id UNIQUE (order_id)
);

CREATE INDEX idx_orders_customer ON orders (customer_id);

-- Transactional outbox: written in the SAME transaction as the order.
CREATE TABLE outbox_events (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    event_id       VARCHAR(40)   NOT NULL,
    event_type     VARCHAR(60)   NOT NULL,
    aggregate_id   VARCHAR(40)   NOT NULL,
    destination    VARCHAR(100)  NOT NULL,
    payload        VARCHAR(4000) NOT NULL,
    status         VARCHAR(20)   NOT NULL,
    attempts       INT           NOT NULL DEFAULT 0,
    last_error     VARCHAR(500),
    created_at     TIMESTAMP(6)  NOT NULL,
    sent_at        TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_outbox_event_id UNIQUE (event_id)
);

CREATE INDEX idx_outbox_status_id ON outbox_events (status, id);
CREATE INDEX idx_outbox_aggregate ON outbox_events (aggregate_id);

-- Idempotent consumer for PaymentCompleted / PaymentFailed events.
CREATE TABLE processed_events (
    event_id     VARCHAR(40)  NOT NULL,
    processed_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (event_id)
);
