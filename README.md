# msi-global-order-payment

Order and Payment platform built as two Spring Boot microservices that communicate through ActiveMQ.

Demonstrates ACID transactions, the transactional outbox, idempotent consumers, retries, and a dead letter queue.

| Stack | Choice |
|---|---|
| Language / framework | Java 21, Spring Boot 3.3, Spring Data JPA, Flyway |
| Databases | MySQL 8 — one schema and one DB user per service |
| Messaging | ActiveMQ Classic, per-queue DLQs (`DLQ.<queue>`) |
| Run | `docker compose up --build` |

```
Client --REST--> order-service --OrderCreated--> ActiveMQ --> payment-service
                       ^                                           |
                       +--- PaymentCompleted / PaymentFailed <-----+
```

Docs:
- [docs/design.md](docs/design.md) — architecture, patterns, use case / sequence / state diagrams, data model, dual-write rationale, failure scenarios
- [docs/retry-dlq.md](docs/retry-dlq.md) — retry count, delays, DLQ names, diagnosis, safe replay

## Design choices (short)

| Area | Choice |
|---|---|
| Microservice patterns | Transactional outbox, database-per-service, event-driven choreography |
| OOAD patterns | **Strategy** (`PaymentProcessor` / `MockPaymentProcessor`), **State** (`OrderStatus` transitions) |
| Idempotency | Payment Service: unique `order_id`. Order Service: `processed_events.event_id` |
| Consistency | Strict ACID inside each service; eventual consistency between services via at-least-once messaging |

Why not “update the DB, then publish to ActiveMQ”? Those are two systems with no shared transaction. Commit-then-publish can leave an order with no event; publish-then-commit can charge for an order that never existed. The outbox writes the event in the same DB transaction as the business change and publishes afterwards. Full explanation and the failure-scenario table: [docs/design.md](docs/design.md).

## Prerequisites

- Docker with Compose v2
- JDK 21 + Maven 3.9+ only if you run tests or services outside Docker

## Run

```bash
docker compose up --build
```

First build downloads dependencies and takes a few minutes. Use `-d` to run in the background.

| What | URL / address | Credentials |
|---|---|---|
| Order Service | http://localhost:8081 | |
| Payment Service | http://localhost:8082 | |
| ActiveMQ console | http://localhost:8161 | admin / admin |
| ActiveMQ (OpenWire) | tcp://localhost:61616 | admin / admin |
| MySQL | localhost:3306 | root / root |

Health (MySQL + ActiveMQ):

```bash
curl -s localhost:8081/actuator/health
curl -s localhost:8082/actuator/health
```

Both should show `"status":"UP"` with `db` and `jms` also `UP`.

## Try the happy path

```bash
curl -s -X POST localhost:8081/api/orders \
  -H 'Content-Type: application/json' \
  -d '{"customerId":1001,"amount":150.00,"currency":"SGD"}'
```

Copy `orderId`, wait a few seconds:

```bash
curl -s localhost:8081/api/orders/ORD-xxxxxxxx/status
curl -s localhost:8082/api/payments/ORD-xxxxxxxx
```

Expect order `PAID` and payment `COMPLETED`.

### Demo customers (mock gateway)

| customerId | Behaviour |
|---|---|
| any other | payment succeeds → order `PAID` |
| `9999` | declined → order `PAYMENT_FAILED` |
| `5556` | gateway fails twice, then succeeds (retry) |
| `5555` | gateway always times out → after ~60s message is in `DLQ.order.created`, order stays `PAYMENT_PROCESSING` |

### Outages you can try

```bash
docker compose stop payment-service   # create orders; messages wait on the queue
docker compose start payment-service  # they are processed when it comes back

docker compose stop activemq          # create still succeeds (outbox stays NEW)
docker compose start activemq         # publisher retries and catches up
```

## REST API

| Method | Path | Result |
|---|---|---|
| POST | `/api/orders` | `201` with order (`PENDING`), `400` if invalid |
| GET | `/api/orders/{orderId}` | `200`, `404` |
| POST | `/api/orders/{orderId}/cancel` | `200`, `409` if not `PENDING`, `404` |
| GET | `/api/orders/{orderId}/status` | `200` `{orderId, status}`, `404` |
| GET | `/api/payments/{orderId}` | `200` payment view, `404` if not processed |

Order states: `PENDING` → `PAYMENT_PROCESSING` → `PAID` or `PAYMENT_FAILED`. `CANCELLED` only from `PENDING`.

Event shape (every event has a unique `eventId`):

```json
{
  "eventId": "EVT-9F3A1C2B7D10",
  "eventType": "OrderCreated",
  "orderId": "ORD-7450C62F3D49",
  "customerId": 1001,
  "amount": 150.00,
  "currency": "SGD"
}
```

## Failure scenarios (summary)

| Scenario | Expected behaviour |
|---|---|
| DB failure on create | Transaction rolls back; no order, no outbox row, nothing published |
| ActiveMQ down | Create still succeeds; outbox stays `NEW` and is published when the broker returns |
| Payment Service down | Durable `order.created` messages wait until the service is back |
| Duplicate / redelivered `OrderCreated` | Exactly one `payment_transaction` (`UNIQUE order_id`) |
| Payment declined | `PaymentFailed`; order becomes `PAYMENT_FAILED` (not retried) |
| Transient gateway failure | Redeliver with back-off; after 5 redeliveries → `DLQ.order.created` |

Detail, which tests cover each case, and DLQ replay: [docs/design.md](docs/design.md) and [docs/retry-dlq.md](docs/retry-dlq.md).

## Tests

Use **JDK 21** (Mockito / Byte Buddy in these tests do not support newer JDKs yet). Point `JAVA_HOME` at a JDK 21 install, then run the tests:

```bash
# macOS
export JAVA_HOME=$(/usr/libexec/java_home -v 21)

# Linux (adjust the path to your install; examples below)
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk
# export JAVA_HOME=/usr/lib/jvm/temurin-21-jdk-amd64

# Windows (PowerShell) — adjust the path to your install
# $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21"
# $env:JAVA_HOME = "C:\Program Files\Java\jdk-21"

java -version   # should report 21.x
cd order-service && mvn test       # unit, API, TX, outbox, payment-result, DLQ
cd ../payment-service && mvn test  # processor, idempotency, crash-before-ACK, retry/DLQ
```

On Windows Command Prompt use `set JAVA_HOME=...` instead of `$env:JAVA_HOME`. If `java -version` is already 21 and Maven uses that JDK, you can skip setting `JAVA_HOME`.

Embedded ActiveMQ + H2 (MySQL mode). Docker is not required for tests.

| Required area | Where |
|---|---|
| Unit | `OrderStatusTest`, `MockPaymentProcessorTest` |
| Repository | `OrderRepositoryTest`, `PaymentRepositoryTest` |
| REST | `OrderApiTest` |
| Transactions | `OrderTransactionTest`, `PaymentTransactionTest` |
| ActiveMQ producer/consumer | `OutboxPublisherTest`, `PaymentFlowTest`, `PaymentResultListenerTest` |
| Duplicate / idempotency | `PaymentFlowTest`, `PaymentCrashBeforeAckTest`, `PaymentResultListenerTest` |

## Database

```bash
docker compose exec mysql mysql -uroot -proot orders_db
docker compose exec mysql mysql -uroot -proot payments_db
```

| Schema | User | Tables |
|---|---|---|
| `orders_db` | `order_app` | `orders`, `outbox_events`, `processed_events` |
| `payments_db` | `payment_app` | `payment_transaction`, `outbox_events` |

## Stop / reset

```bash
docker compose down        # keep volumes
docker compose down -v     # wipe MySQL and ActiveMQ data
```

Use `down -v` after editing a Flyway migration (checksum mismatch otherwise).

## Layout

```
order-service/     orders, transactional outbox, payment-result consumer
payment-service/   OrderCreated consumer, mocked gateway, outbox
activemq/          image with individualDeadLetterStrategy (DLQ.<queue>)
mysql-init/        creates both schemas and users
docs/              design + retry/DLQ runbook
docker-compose.yml
```

## Troubleshooting

| Symptom | Fix |
|---|---|
| Port 3306 / 8081 / 8082 / 8161 / 61616 in use | Stop the other process, or change the left-hand port in `docker-compose.yml` |
| Service container exited | `docker compose logs order-service` (or `payment-service`), then `docker compose up -d` |
| `Flyway ... checksum mismatch` | `docker compose down -v` |
| `mvn test` fails on Java 23+ | Point `JAVA_HOME` at JDK 21 (see [Tests](#tests) for macOS / Linux / Windows) |
