CREATE TABLE payment_transaction (
    id             BIGINT         NOT NULL AUTO_INCREMENT,
    transaction_id VARCHAR(40)    NOT NULL,
    order_id       VARCHAR(40)    NOT NULL,
    customer_id    BIGINT,
    status         VARCHAR(20)    NOT NULL,
    amount         DECIMAL(19, 2),
    currency       VARCHAR(3),
    failure_reason VARCHAR(255),
    created_at     TIMESTAMP(6)   NOT NULL,
    updated_at     TIMESTAMP(6)   NOT NULL,
    PRIMARY KEY (id),
    -- The UNIQUE constraints are the last line of defence for idempotency.
    CONSTRAINT uk_payment_transaction_id UNIQUE (transaction_id),
    CONSTRAINT uk_payment_order_id UNIQUE (order_id)
);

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
