# Retry, redelivery and Dead Letter Queue

## Failure classification

| Failure | Example | Handling |
|---|---|---|
| **Transient** | gateway timeout, 503, network blip | exception, rollback, **retry with back-off**, then DLQ |
| **Permanent business** | amount over limit, unsupported currency, declined card | stored as `FAILED` and published as `PaymentFailed`; message **acknowledged, never retried** |
| **Poison message** | unparseable JSON, missing `orderId` | **moved to the DLQ immediately** (retrying cannot help) |

## Configuration (`app.jms.redelivery.*`)

| Setting | Value |
|---|---|
| Retry count | **5 redeliveries** (6 attempts in total) |
| Redelivery delay | **2s initial, exponential back-off x2**: 2s, 4s, 8s, 16s, 32s (about 62s before giving up) |
| DLQ name | **`DLQ.order.created`** (one DLQ per queue: `DLQ.<queue>`) |

How it works:
- Listener sessions are transacted. When the listener throws, the session rolls back and ActiveMQ's client-side `RedeliveryPolicy` redelivers after the delay. The DB transaction is rolled back at the same time, so a failed attempt leaves nothing behind.
- After the last redelivery the client sends a poison ack and the **broker** moves the message to the DLQ.
- The per-queue DLQ name comes from `individualDeadLetterStrategy` with `queuePrefix="DLQ."`, set in [`activemq/Dockerfile`](../activemq/Dockerfile) (and replicated in the test broker).
- The Order Service uses the same policy for `payment.completed` / `payment.failed` (DLQs `DLQ.payment.completed` and `DLQ.payment.failed`).

Demo accounts (mock rules in `application.yml`):

| customerId | Behaviour |
|---|---|
| any other | payment succeeds |
| `9999` | declined (permanent, `PAYMENT_FAILED`) |
| `5556` | gateway fails twice then succeeds (shows retry) |
| `5555` | gateway always times out (ends in `DLQ.order.created`) |

```bash
curl -X POST localhost:8081/api/orders -H 'Content-Type: application/json' \
  -d '{"customerId":5555,"amount":20.00,"currency":"SGD"}'
# ~60s later the message is in DLQ.order.created and the order is still PAYMENT_PROCESSING
```

## Failure diagnosis

1. Open the ActiveMQ console (http://localhost:8161, admin / admin) and look at **Queues** for any non-empty `DLQ.*`.
2. Browse the message. Useful properties:
   - `dlqDeliveryFailureCause` (set by the broker) confirms why it was dead-lettered, e.g. `Delivery[6] exceeds redelivery policy limit ... maximumRedeliveries = 5`. The actual exception (e.g. `Payment gateway timeout`) is in the payment-service logs, see step 3.
   - `dlqReason` (set by Payment Service for poison messages), e.g. `Malformed JSON ...`
   - the body contains `orderId` and `eventId`
3. Check the service logs: `docker compose logs payment-service | grep ORD-XXXX`.
4. Check state: `GET :8082/api/payments/{orderId}` (404 means no payment was recorded) and `GET :8081/api/orders/{orderId}/status`.
5. Decide: transient cause (gateway outage) -> fix and replay; bad data -> fix the producer, do not replay.

## Safe replay process

Replay is safe because Payment Service is idempotent on `order_id`.

1. **Fix the root cause first** (gateway back up, bug fixed and deployed). Replaying earlier just sends the message back to the DLQ.
2. Verify with `GET /api/payments/{orderId}` whether a payment already exists. If it does (status `COMPLETED`/`FAILED`), do **not** replay; the message is redundant.
3. In the console, open `DLQ.order.created`, select the message and use **Move** to `order.created` (or move all after a bulk outage). Replay a few first and watch the logs.
4. Confirm: the DLQ drains, `payment_transaction` has exactly one row per order, and the order reaches `PAID` / `PAYMENT_FAILED`.
5. Never edit and re-send the body by hand: `eventId` and `orderId` must stay the same so deduplication keeps working.
6. If a message must be discarded (poison, bad data), purge only that message and record the `orderId` / `eventId` in the incident notes.

Replaying a message twice, or replaying one that actually succeeded, is harmless: the second delivery finds the existing payment and is acknowledged without charging again (`PaymentFlowTest.replayingADeadLetteredMessageIsSafeOnceTheCauseIsFixed`).
