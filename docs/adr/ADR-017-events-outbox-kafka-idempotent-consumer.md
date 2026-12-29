# ADR-017: Transactional outbox, Kafka relay, idempotent consumer and dead-letter topic

- Status: Accepted
- Date: 2026-12-29

## Context
A completed transfer must tell other parts of the system (here: notifications) without a second write that can disagree with the first. Writing to the database and then to Kafka are two systems with no shared transaction: crash between them and either the money moved with no event, or an event exists for money that never moved. Week 6 closes that gap.

## Decisions

**1. Transactional outbox.** `TransferService` appends events to the `outbox_events` table inside the same database transaction as the ledger entry. `OutboxService.append` uses `Propagation.MANDATORY`: calling it with no transaction is an error, so nobody can accidentally write an event outside the business change. If the transfer rolls back, so does its event. A replayed (idempotent) transfer records nothing.

**2. A relay publishes; it does not decide.** `OutboxRelay.relayBatch()` runs in one transaction: `select ... order by seq limit N for update skip locked`, send each row to Kafka and wait for the broker ack, then set `published_at`. Two relay instances never take the same rows (checked on PostgreSQL 16 with two sessions). On a send failure the relay records the failure (`attempts`, `last_error`) and STOPS the batch, so a later event never overtakes an earlier one. Rows whose `attempts` reach `max-attempts` (20) are parked and skipped, which unblocks the queue but needs a human; it is logged.

**3. Delivery is at-least-once, so consumers must be idempotent.** If the process dies after Kafka acks but before `published_at` commits, the row is sent again. That is the price of never losing an event. Exactly-once is not claimed.

**4. Kafka settings.** Producer `acks=all` with idempotence on; the message key is the aggregate id (all events of one transfer or account stay in order on one partition); headers carry `event-id` and `event-type`. Topics `harbour.transfers.events` and `harbour.accounts.events`, each with a `.DLT` twin, 3 partitions, replication factor 1 (single dev broker, KRaft, no ZooKeeper).

**5. Idempotent consumer.** `NotificationService.handle` first inserts `(consumer, event_id)` into `processed_events` with `on conflict do nothing`, in the same transaction as the notification inserts. A second delivery inserts nothing and returns. A unique constraint on `notifications (source_event_id, customer_id, type)` is a second line of defence.

**6. Poison messages go to the dead-letter topic.** The listener's `DefaultErrorHandler` retries transient failures 3 times at 500 ms, then publishes to `<topic>.DLT`. A message that can never succeed (missing header, unparseable payload, missing field: `PoisonMessageException`) is not retried and goes straight to the DLT, so one bad message cannot block the partition behind it.

**7. Events carry state, not references.** Events hold customer ids and account numbers so the consumer needs no call back into other modules. Notifications mask account numbers (`****1234`).

**8. Low balance fires on the crossing, not on being low.** `LowBalanceRule` triggers only when a transfer moves the sender from at-or-above the threshold (default 100.00) to below it. An account that stays low is not re-notified on every transfer.

**9. Master switch.** `harbour.events.enabled` (default true) turns the relay, scheduler, Kafka producer, consumer, error handler and topics on or off. Events are still written to the outbox when it is off. Most tests run with it off so they need no broker; `NotificationEventFlowTest` runs the real flow against a Testcontainers Kafka.

## Known gaps
- Low balance is detected for transfers only, not for withdrawals.
- No retention: published outbox rows and `processed_events` grow forever. A cleanup job is needed.
- Head-of-line blocking: one unpublishable event delays everything behind it until it is parked after 20 attempts.
- Ordering holds per aggregate key only, not across topics.
- Polling (1 s) adds latency; a production system might use CDC (Debezium) instead.
- The DLT is inspected by hand (`kafka-console-consumer`); there is no replay tool.
- Closes the audit-trail limit noted in ADR-016 only in principle: the audit table still uses the Week 5 after-commit write; moving it onto the outbox is future work.

## Consequences
- Adding an event type means: a record in `shared/events`, an append in the producing service, a case in the consumer, and a test that delivers it twice.
- A running broker is required for the full flow (`docker compose up -d`); `./mvnw verify` needs Docker for Testcontainers and pulls `apache/kafka:3.8.0` on the first run.
