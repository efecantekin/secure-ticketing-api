# ADR-003: Optimistic Locking with @Retryable for Zero Overbooking

## Status
Accepted

## Context
High-concurrency ticket sales create race conditions where parallel requests read available seats simultaneously and risk overbooking.

## Decision
Use JPA `OPTIMISTIC_FORCE_INCREMENT` on `EventProjection` combined with Spring `@Retryable` (jittered exponential/fixed backoff) instead of pessimistic row locks.

## Consequences
- Eliminates database connection pool starvation caused by long-held pessimistic locks.
- Verified under parallel load (10 concurrent threads competing for 3 seats -> 3 succeeded, 7 rejected, 0 overbooked).