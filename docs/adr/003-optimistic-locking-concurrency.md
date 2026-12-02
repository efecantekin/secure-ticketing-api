# ADR-003: Optimistic force-increment locking with retry to prevent overselling

## Status
Accepted

## Context
The check "requested ≤ capacity − reserved" followed by an insert is a classic check-then-act race:
two transactions both read 1 free seat and both insert. A plain `@Version` on the reservation does
not help, because the conflicting transactions insert **different** rows.

## Decision
Make every booking transaction write to one shared row, the event projection, so conflicts become
detectable:

```text
SELECT projection WITH LockModeType.OPTIMISTIC_FORCE_INCREMENT   -- version++ at commit
reserved = SUM(seats) of CONFIRMED + unexpired PENDING reservations   -- see ADR-006
if requested > capacity - reserved → 409 Conflict
INSERT reservation (+ outbox row + audit row)
COMMIT
```

Of two transactions that read the same version, only the first commit succeeds. The second gets an
`OptimisticLockingFailureException` and is retried by Spring Framework 7's `@Retryable`
(up to 10 retries, 15 ms delay, 10 ms jitter) with a fresh count. If retries run out, the client
gets 409 ("concurrent update, retry"). Overselling is never the fallback.

`Reservation` also carries `@Version`, so a concurrent confirm, cancel or hold expiry on the same
reservation cannot silently overwrite each other. Confirming a hold takes the same projection lock as
booking, because a confirm near the hold deadline can also turn seats a booking saw as free into taken
seats (ADR-006).

## Alternatives considered
- **Pessimistic lock (`SELECT … FOR UPDATE`).** Also correct and simpler to reason about, but it holds
  a row lock and a connection for the whole transaction, so under a spike requests queue on the lock
  and exhaust the pool. A good choice if contention per event becomes extreme; it is a one-line change
  of the lock mode.
- **Atomic conditional update** (`UPDATE … SET reserved = reserved + :n WHERE reserved + :n <= capacity`).
  The fastest option, but it needs a denormalized counter that must stay in sync with the reservation rows.
- **Serializable isolation.** Correct, but behaves differently across databases (H2 vs PostgreSQL) and
  causes more retries.

## Consequences
- No row lock held while the request runs; conflicts are cheap retries.
- Verified by `ReservationConcurrencyIntegrationTest`: 40 threads racing for 10 seats sell exactly 10;
  20 threads requesting 3 seats each against capacity 10 sell exactly 9. As a mutation check, removing
  the lock makes both tests fail; the multi-seat test sells 60 seats instead of 9, so the tests really
  detect overselling.
- Under extreme contention on a single event, some requests may exhaust retries and receive 409 even
  though seats remain; clients can safely retry with the same Idempotency-Key (ADR-004).
