# Week 6 study guide: events for a C# developer

Week 6 answers one question: how do you change the database *and* tell the rest of the world, when you cannot do both atomically? The answer, the transactional outbox, is the same one MassTransit and NServiceBus offer.

## Suggested reading order
1. `V5__events.sql`: three tables, one idea each (`outbox_events`, `processed_events`, `notifications`).
2. `transfers/application/TransferService.recordEvents`: the only place events are born.
3. `outbox/application/OutboxService` and `OutboxServiceTest`: `MANDATORY` transactions.
4. `outbox/application/OutboxRelay` and `OutboxRelayTest`: batch, ack, mark, stop on failure.
5. `outbox/infra/JdbcOutboxRepository`: `for update skip locked`.
6. `notifications/application/NotificationService` and its test: idempotency and poison handling.
7. `notifications/infra/KafkaNotificationConsumer`, `NotificationKafkaConfig`: header parsing, retry, dead-letter.
8. `NotificationEventFlowTest`: the whole path against a real Kafka.
9. `docs/adr/ADR-017`.

## Concept map
| Java / Spring (this repo) | C# / .NET counterpart |
|---|---|
| Outbox table written in the business transaction | MassTransit EF Core Outbox, NServiceBus Outbox, or hand-rolled with `DbContext.SaveChanges` |
| `@Transactional(propagation = MANDATORY)` | asserting `Database.CurrentTransaction != null` |
| `@Scheduled` poller (`OutboxScheduler`) | `BackgroundService` with `PeriodicTimer` |
| `select ... for update skip locked` | `FromSqlRaw` with `FOR UPDATE SKIP LOCKED`, or `UPDLOCK, READPAST` hints in SQL Server |
| `KafkaTemplate.send(...).get()` | `IProducer.ProduceAsync` (Confluent.Kafka) awaited |
| `@KafkaListener` | `IConsumer.Consume` loop or a MassTransit consumer |
| `DefaultErrorHandler` + `DeadLetterPublishingRecoverer` | MassTransit `_error` queue, Azure Service Bus dead-letter queue |
| `processed_events` insert `on conflict do nothing` | MassTransit inbox / idempotent consumer table |
| `@ConditionalOnProperty` | `if (config.GetValue<bool>(...)) services.AddHostedService<...>()` |
| Testcontainers `KafkaContainer` | Testcontainers for .NET, same idea |

## Ideas worth owning
- **At-least-once plus idempotent consumer is how "exactly once" is built in practice.** Duplicates are normal; harmlessness is the design.
- **Why the relay stops on failure.** Skipping a failed row and sending the next would reorder events. Order matters more than speed here; parking after 20 attempts is the escape hatch.
- **Why `skip locked`.** Two relays can run side by side without waiting on each other or double-sending.
- **Poison versus transient.** Retrying a bad payload 3 times only wastes time; classify it and dead-letter it at once.
- **The crossing rule for low balance.** State change, not state, is what deserves a notification.

## Try it
```bash
docker compose up -d
./mvnw spring-boot:run
# make a transfer as a customer, then:
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/notifications?page=0&size=20"
# inspect the dead-letter topic:
docker exec harbour-kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic harbour.transfers.events.DLT --from-beginning
```

## Exercises
1. Stop Kafka, make three transfers, restart Kafka. What happens to the outbox rows, and in what order do notifications arrive?
2. Delete the `processed_events` row for an event and redeliver it. What stops a second notification?
3. Extend the low-balance rule to withdrawals. Which module should emit the event?
