# ADR-002: Transactional outbox with Kafka and idempotent consumers

## Status
Accepted

## Context
Event-service and reservation-service each need part of the other's state:

- reservation-service needs an event's **capacity** and **published** flag to accept bookings;
- event-service needs **reserved seat counts** to show `availableSeats` and to stop capacity from
  dropping below what is already sold.

Writing to the database and then publishing to Kafka in the same request is a dual write: if the
process crashes between the two, the services diverge permanently.

## Decision
1. **Outbox:** the business change and an `outbox_events` row are written in the same local
   transaction ([`OutboxWriter`](../../common-core/src/main/java/com/inghubs/ticketing/outbox/OutboxWriter.java)
   requires an active transaction, `Propagation.MANDATORY`).
2. **Relay:** [`OutboxPublisher`](../../common-core/src/main/java/com/inghubs/ticketing/outbox/OutboxPublisher.java)
   polls unpublished rows in creation order and sends them to Kafka, keyed by event id (ordered per event).
   It stops at the first failure, so ordering is preserved, and retries on the next poll.
3. **Idempotent consumers** (delivery is at least once):
   - `EventLifecycleConsumer` applies full-state upserts, so redelivery is harmless.
   - `ReservationEventConsumer` records `reservationId:status` in `processed_reservation_messages`
     in the same transaction as the counter update, and skips a message it has already applied.
   - Unparseable messages (poison pills) and messages with an unexpected status are logged and
     skipped; other failures are rethrown so the Kafka error handler retries them.
4. Producer uses `acks=all` and `enable.idempotence=true`.

## Alternatives considered
- **Synchronous REST call from reservation-service to event-service.** Couples availability and
  latency: if event-service is down, nobody can book.
- **Change data capture (Debezium).** More robust relay with no polling, but heavy infrastructure for
  this scope. The outbox table is CDC-ready if needed later.

## Consequences
- No lost or phantom events, without distributed transactions.
- Read models lag by roughly the poll interval (1 s by default). The authoritative oversell check
  always runs in reservation-service, so the lag affects only what `availableSeats` displays.
- Tested: `ReservationEventConsumerIntegrationTest` redelivers messages and asserts they are applied once.
