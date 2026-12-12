# msi-global-order-payment

A take-home practical coding assignment: an Order and Payment platform built from two Spring Boot microservices that communicate through ActiveMQ.

- Java 21, Spring Boot 3.3, Spring Data JPA, Flyway
- MySQL 8 (one schema and one DB user per service)
- ActiveMQ Classic
- Docker Compose for the whole environment

Architecture, use case and sequence diagrams and the data model are in [docs/design.md](docs/design.md).

## Current status

The environment and database schemas are in place and both services start and connect to MySQL and ActiveMQ. The business features (REST API, outbox, payment consumer, retry/DLQ) are being added step by step, see the git history.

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
