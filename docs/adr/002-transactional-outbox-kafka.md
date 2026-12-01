# ADR-002: Transactional Outbox Pattern with Apache Kafka

## Status
Accepted

## Context
Updating local database state and publishing a Kafka message directly in the same request risks dual-write inconsistencies if either operation fails.

## Decision
Persist domain changes and outbox events atomically within the same local PostgreSQL transaction, then relay unpublished outbox rows to Kafka (`ticketing.event.lifecycle`, `ticketing.reservation.lifecycle`).

## Consequences
- Guarantees at-least-once event delivery without distributed 2PC transactions.
- `event-service` maintains a local seat availability projection (`availableSeats`) synchronized across creations, confirmations, and cancellations.