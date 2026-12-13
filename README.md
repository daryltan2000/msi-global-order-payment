# msi-global-order-payment

A take-home practical coding assignment: an Order and Payment platform built from two Spring Boot microservices that communicate through ActiveMQ.

- Java 21, Spring Boot 3.3, Spring Data JPA, Flyway
- MySQL 8 (one schema and one DB user per service)
- ActiveMQ Classic
- Docker Compose for the whole environment

Architecture, use case and sequence diagrams and the data model are in [docs/design.md](docs/design.md).

## Current status

- Environment, schemas and both services start and connect to MySQL and ActiveMQ.
- **Order Service** exposes the REST API, writes the order and outbox event in one transaction, and publishes `OrderCreated` to ActiveMQ.
- **Payment Service** consumes `OrderCreated`, runs a mocked payment (idempotent on `order_id`), and publishes `PaymentCompleted` / `PaymentFailed`.
- Order Service does **not** apply payment results yet, so order status stays `PAYMENT_PROCESSING` after payment. Custom per-queue DLQ config is next.

## Prerequisites

- Docker with Docker Compose v2
- Nothing else is required to run it. Java and Maven are only needed if you want to build outside Docker (JDK 21 and Maven 3.9+).

## Run

```bash
docker compose up --build
```

The first build downloads Maven dependencies and takes a few minutes. Run it in the background with `-d` if you prefer.

| What | URL / address | Credentials |
|---|---|---|
| Order Service | http://localhost:8081 | |
| Payment Service | http://localhost:8082 | |
| ActiveMQ web console | http://localhost:8161 | admin / admin |
| ActiveMQ broker (OpenWire) | tcp://localhost:61616 | admin / admin |
| MySQL | localhost:3306 | root / root |

## Check that it works

Each service exposes a health endpoint that checks MySQL and ActiveMQ:

```bash
curl localhost:8081/actuator/health
curl localhost:8082/actuator/health
```

Both should return `"status":"UP"` with `db` and `jms` components `UP`.

### Create an order (Order Service)

```bash
curl -X POST localhost:8081/api/orders -H 'Content-Type: application/json' \
  -d '{"customerId":1001,"amount":150.00,"currency":"SGD"}'

# replace ORD-... with the orderId from the response
curl localhost:8081/api/orders/ORD-...
curl localhost:8081/api/orders/ORD-.../status
curl -X POST localhost:8081/api/orders/ORD-.../cancel   # only while PENDING
```

Within about a second the outbox publisher moves the order to `PAYMENT_PROCESSING`, Payment Service consumes the message, and you can look up the payment:

```bash
curl localhost:8082/api/payments/ORD-...
```

Expect `"status":"COMPLETED"` (or `"FAILED"` for declined cases below). The order itself stays `PAYMENT_PROCESSING` until the next step wires payment-result handling.

Demo customers for the mock gateway:

| customerId | Behaviour |
|---|---|
| any other | payment succeeds |
| `9999` | declined → `PaymentFailed` |
| `5556` | gateway fails twice, then succeeds (retry) |
| `5555` | gateway always times out (retried, then dead-lettered) |

| Method | Path | Result |
|---|---|---|
| POST | `/api/orders` | `201`, order is `PENDING` |
| GET | `/api/orders/{orderId}` | `200`, `404` |
| POST | `/api/orders/{orderId}/cancel` | `200`, `409` if not `PENDING`, `404` |
| GET | `/api/orders/{orderId}/status` | `200` `{orderId, status}`, `404` |
| GET | `/api/payments/{orderId}` | `200` payment view, `404` if not processed yet |

### Run tests

Use **JDK 21** (Mockito in these tests does not support newer JDKs yet):

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # or your JDK 21 path
cd order-service && mvn test
cd ../payment-service && mvn test
```

Uses an embedded ActiveMQ broker and H2 (MySQL mode). Docker is not required.

### Look at the database

Flyway creates the tables on startup. Open a MySQL shell inside the container:

```bash
docker compose exec mysql mysql -uroot -proot orders_db
docker compose exec mysql mysql -uroot -proot payments_db
```

```sql
SHOW TABLES;
DESCRIBE orders;
```

| Schema | Tables |
|---|---|
| `orders_db` (user `order_app`) | `orders`, `outbox_events`, `processed_events` |
| `payments_db` (user `payment_app`) | `payment_transaction`, `outbox_events` |

Each service can only access its own schema.

## Stop and reset

```bash
docker compose down        # stop, keep data
docker compose down -v     # stop and delete all data (fresh database next time)
```

Use `down -v` if you change a migration file, because Flyway rejects changed migrations on an existing database.

## Running a service without Docker

Start only the infrastructure, then run a service from your IDE or Maven:

```bash
docker compose up -d mysql activemq
cd order-service && mvn spring-boot:run      # port 8081
cd payment-service && mvn spring-boot:run    # port 8082
```

The defaults in each `application.yml` point at `localhost`. Every setting can be overridden with the environment variables `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` and `ACTIVEMQ_URL`.

## Repository layout

```
order-service/     Spring Boot app: orders and their outbox
payment-service/   Spring Boot app: payments and their outbox
mysql-init/        creates orders_db and payments_db with one user each
docs/              design document and diagrams
docker-compose.yml
```

## Troubleshooting

| Symptom | Fix |
|---|---|
| Port 3306, 8081, 8082, 8161 or 61616 already in use | Stop the other process, or change the left-hand port in `docker-compose.yml` |
| A service container exited | `docker compose logs order-service` (or `payment-service`) shows why. After fixing it, `docker compose up -d` starts it again |
| `Flyway ... checksum mismatch` | You edited an applied migration, run `docker compose down -v` |
