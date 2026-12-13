# Design

## Architecture

```mermaid
flowchart LR
    Client -->|REST| OrderService
    OrderService --> OrdersDB[(orders_db)]
    OrderService -->|OrderCreated| MQ[[ActiveMQ]]
    MQ -->|order.created| PaymentService
    PaymentService --> PaymentsDB[(payments_db)]
    PaymentService -->|PaymentCompleted / PaymentFailed| MQ
    MQ -->|payment.completed / payment.failed| OrderService
```

| Concern | Choice |
|---|---|
| Services | `order-service` (8081) and `payment-service` (8082), separate Maven projects and Spring Boot apps |
| Data | One MySQL server, **one schema and one DB user per service** (`orders_db`/`order_app`, `payments_db`/`payment_app`). No cross-schema access. Schema managed by Flyway. |
| Messaging | ActiveMQ Classic. Queues: `order.created`, `payment.completed`, `payment.failed` |

## Patterns used (so far)

- **Transactional Outbox** (both services): business change and outbox row commit together; a scheduled poller publishes afterwards.
- **State**: `OrderStatus` declares legal transitions and `Order.transitionTo()` enforces them.
- **Strategy**: `PaymentProcessor` with `MockPaymentProcessor`. A real gateway can replace the mock without touching transaction or messaging code.
- **Idempotent consumer** (Payment Service): dedupe on `payment_transaction.order_id` (UNIQUE). A redelivered `OrderCreated` does not charge twice.

## Use case diagram

```mermaid
flowchart LR
    Customer([Customer])
    Gateway([Payment Gateway - mocked])

    subgraph Platform [Order and Payment Platform]
        UC1(Create order)
        UC2(View order)
        UC3(Check order status)
        UC4(Cancel order)
        UC5(Process payment)
        UC6(Apply payment result to order)
    end

    Customer --- UC1
    Customer --- UC2
    Customer --- UC3
    Customer --- UC4
    UC5 --- Gateway
    UC1 -.->|OrderCreated event| UC5
    UC5 -.->|PaymentCompleted / PaymentFailed event| UC6
```

## Sequence diagram - happy path

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant O as OrderService
    participant ODB as orders_db
    participant MQ as ActiveMQ
    participant P as PaymentService
    participant PDB as payments_db

    C->>O: POST /api/orders
    Note over O,ODB: one transaction
    O->>ODB: insert orders (PENDING) + outbox_events (NEW)
    O-->>C: 201 Created (PENDING)

    loop every 1s
        O->>ODB: select outbox_events where NEW
    end
    O->>MQ: send OrderCreated (order.created)
    Note over O,ODB: one transaction
    O->>ODB: outbox_events SENT + order PAYMENT_PROCESSING

    MQ->>P: deliver OrderCreated
    Note over P,PDB: one transaction
    P->>PDB: payment already exists for order? no
    P->>PDB: mock payment, insert payment_transaction + outbox_events (NEW)
    P->>MQ: ACK OrderCreated
    P->>MQ: outbox publisher sends PaymentCompleted or PaymentFailed

    MQ->>O: deliver PaymentCompleted / PaymentFailed
    Note over O,ODB: one transaction
    O->>ODB: insert processed_events + order PAID / PAYMENT_FAILED
    O->>MQ: ACK
    C->>O: GET /api/orders/ORD-xxx/status
    O-->>C: PAID
```

## Sequence diagram - duplicate / crash before ACK

```mermaid
sequenceDiagram
    participant MQ as ActiveMQ
    participant P as PaymentService
    participant PDB as payments_db

    MQ->>P: OrderCreated EVT-1
    P->>PDB: COMMIT payment_transaction order_id ORD-1
    Note over P: crash before ACK
    MQ->>P: redeliver OrderCreated EVT-1
    P->>PDB: payment for ORD-1 already exists
    P-->>MQ: ACK, nothing charged again
```

## Sequence diagram - ActiveMQ down

```mermaid
sequenceDiagram
    participant C as Client
    participant O as OrderService
    participant ODB as orders_db
    participant MQ as ActiveMQ

    C->>O: POST /api/orders
    Note over O,ODB: one transaction
    O->>ODB: insert orders + outbox_events (NEW)
    O-->>C: 201 Created (PENDING)
    Note over MQ: broker unavailable
    O->>MQ: send OrderCreated
    MQ-->>O: connection error
    O->>ODB: outbox stays NEW, attempts++, last_error set
    Note over O,ODB: next poll retries until the broker is back
    O->>MQ: send OrderCreated
    MQ-->>O: ok
    Note over O,ODB: one transaction
    O->>ODB: outbox SENT + order PAYMENT_PROCESSING
```

## Sequence diagram - cancel versus publish

```mermaid
sequenceDiagram
    participant C as Client
    participant O as OrderService
    participant ODB as orders_db
    participant Pub as OutboxPublisher
    participant MQ as ActiveMQ

    C->>O: POST /api/orders
    O->>ODB: orders PENDING + outbox NEW
    C->>O: POST /api/orders/ORD-xxx/cancel
    Note over O,ODB: one transaction
    O->>ODB: order CANCELLED + outbox SKIPPED
    Pub->>ODB: fetch NEW (empty for this order)
    Note over Pub,MQ: nothing is published
```

Cancel marks every remaining `NEW` outbox row `SKIPPED` in the same transaction. The publisher also re-checks `stillPublishable` just before sending, which narrows the race if cancel commits after the poller fetched the row. A send that already left the process cannot be recalled; that residual window needs compensation (see payment-result handling later).

## Order states

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> PAYMENT_PROCESSING: OrderCreated published
    PENDING --> CANCELLED: cancel
    PENDING --> PAID: result arrives early
    PENDING --> PAYMENT_FAILED: result arrives early
    PAYMENT_PROCESSING --> PAID: PaymentCompleted
    PAYMENT_PROCESSING --> PAYMENT_FAILED: PaymentFailed
```

Cancel is only allowed while `PENDING`; afterwards the order is already with the payment service, so it returns `409`. Moving to `PAYMENT_PROCESSING` is a conditional update: only when the order is still `PENDING`, so an early payment result cannot be overwritten.

## Data model

Each service owns its schema. The two schemas share no foreign keys; they only share the business key `order_id`, carried in events. The dotted lines below are logical links (rows written in the same transaction), not database foreign keys.

```mermaid
erDiagram
    ORDERS {
        bigint id PK
        varchar order_id UK "ORD-xxxx business key"
        bigint customer_id
        decimal amount
        varchar currency
        varchar status "PENDING, PAYMENT_PROCESSING, PAID, PAYMENT_FAILED, CANCELLED"
        bigint version "optimistic lock"
        timestamp created_at
        timestamp updated_at
    }
    OUTBOX_EVENTS_ORDER {
        bigint id PK
        varchar event_id UK "EVT-xxxx"
        varchar event_type
        varchar aggregate_id "order_id"
        varchar destination "queue name"
        varchar payload "JSON"
        varchar status "NEW, SENT, SKIPPED"
        int attempts
        varchar last_error
        timestamp created_at
        timestamp sent_at
    }
    PROCESSED_EVENTS {
        varchar event_id PK
        timestamp processed_at
    }
    ORDERS ||..o{ OUTBOX_EVENTS_ORDER : "logical link, same transaction"
```

```mermaid
erDiagram
    PAYMENT_TRANSACTION {
        bigint id PK
        varchar transaction_id UK "TXN-xxxx"
        varchar order_id UK "one payment per order"
        bigint customer_id
        varchar status "COMPLETED, FAILED"
        decimal amount
        varchar currency
        varchar failure_reason
        timestamp created_at
        timestamp updated_at
    }
    OUTBOX_EVENTS_PAYMENT {
        bigint id PK
        varchar event_id UK
        varchar event_type "PaymentCompleted, PaymentFailed"
        varchar aggregate_id "order_id"
        varchar destination
        varchar payload
        varchar status "NEW, SENT"
        int attempts
        varchar last_error
        timestamp created_at
        timestamp sent_at
    }
    PAYMENT_TRANSACTION ||..o{ OUTBOX_EVENTS_PAYMENT : "logical link, same transaction"
```

Both outbox tables are physically named `outbox_events`, each in its own schema.
