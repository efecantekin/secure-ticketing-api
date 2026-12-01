# ADR-004: Idempotency-Key semantics for reservation creation

## Status
Accepted

## Context
Clients retry on timeouts. Without protection, a retried `POST /api/events/{id}/reservations`
books seats twice. The case requires an `Idempotency-Key` header on this endpoint.

## Decision
[`IdempotencyService`](../../reservation-service/src/main/java/com/inghubs/ticketing/idempotency/IdempotencyService.java)
wraps the booking:

| Situation | Result |
| :--- | :--- |
| Header missing, blank or longer than 128 characters | 400 |
| New key | Claim the key (IN_PROGRESS) in its own committed transaction, then book |
| Concurrent duplicate while the original runs | Unique constraint violation, then **409** "in progress" |
| Same key + same payload after success | Stored response replayed (201, same reservation id); nothing is booked |
| Same key + **different** payload | **409**; the request hash is SHA-256 of the canonical JSON body |
| Original request failed (sold out, validation, ...) | Claim deleted, so the same key can be retried (nothing was committed) |
| Key older than TTL (24 h) | Reclaimed as new |

Keys are scoped to `POST:/api/events/{eventId}/reservations:user:{userId}`, so two users cannot
collide on (or probe) each other's keys.

The record matches the case's entity: `key, endpoint, requestHash, responseHash, status, createdAt, ttl`,
plus the stored response body used for replay.

## Alternatives considered
- **Also cache failed responses** (Stripe-style). Rejected: a "sold out" answer cached for 24 h would
  hide seats released by cancellations; releasing the key on failure is safe because a failed booking
  commits nothing.
- **Redis instead of the database.** Faster, but loses atomicity with the booking's own database.
  The claim must survive a crash exactly as the reservation does.

## Consequences
- Exactly one reservation per key, even under concurrent duplicates: verified with 15 threads
  sharing a key in `ReservationConcurrencyIntegrationTest`.
- The claim and the booking are separate transactions. A crash between booking and marking the key
  COMPLETED leaves the key IN_PROGRESS until the TTL expires, which is the safe direction: no double booking.
