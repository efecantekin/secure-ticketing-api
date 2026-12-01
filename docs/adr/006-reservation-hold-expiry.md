# ADR-006: PENDING reservations are time-limited holds

## Status
Accepted

## Context
A reservation is created as `PENDING` and later confirmed. PENDING seats must count against capacity,
otherwise two customers could be in checkout for the last seat and both confirm (overselling).
But if a customer abandons checkout, a PENDING reservation would hold its seats **forever** and the
event could appear sold out while seats are actually unused.

## Decision
A PENDING reservation is a **hold** with a deadline, `expiresAt = createdAt + app.reservation.hold-duration`
(default 15 minutes, returned in every reservation response).

1. **Seat counting ignores expired holds.** The seat sum is
   `CONFIRMED + PENDING with expires_at > now`. Seats are released at the deadline itself,
   independent of any background job, so correctness never depends on scheduler timing.
2. **Expired holds cannot be confirmed** (409 "The reservation hold has expired"). Their seats may
   already have been sold to someone else.
3. **Confirm takes the booking lock.** `confirmAtomic` reads the event projection with
   `OPTIMISTIC_FORCE_INCREMENT`, like booking. Without this, a confirm that checked "not expired" at
   `expiresAt − ε` could commit while a booking at `expiresAt + ε` had already counted those seats as
   free: both would succeed and the event would be oversold. With the shared lock, one of the two
   transactions fails on the version check and is retried with fresh data.
4. **A sweeper makes expiry explicit.** `ReservationHoldExpiryJob` (every 30 s) moves expired holds to
   `CANCELLED` in one short transaction per reservation, writes the CANCELLED lifecycle event to the
   outbox (event-service's `availableSeats` goes back up) and audits `RESERVATION_EXPIRED` with actor `SYSTEM`.
5. The status set stays `PENDING / CONFIRMED / CANCELLED`, as the brief specifies. The audit action
   distinguishes an expiry from a customer cancellation.

## Alternatives considered
- **Only a sweeper, no time condition in the seat count.** Simpler query, but seats stay blocked until
  the job runs, and correctness would depend on scheduler health.
- **Only the time condition, no sweeper.** Correct for booking, but reservations stay PENDING in the
  database forever and event-service never learns that seats were released.
- **A separate `EXPIRED` status.** Clearer for reporting, but deviates from the specified model; the
  audit log already records the reason.
- **Database TTL / delayed messages** (for example a Kafka delay topic or a scheduler service).
  Better at very large scale, more infrastructure.
- **No PENDING state** (book = confirm). Simplest, but removes the checkout step the brief describes.

## Consequences
- No reservation can hold seats longer than the configured hold duration.
- Confirm now contends on the same projection row as booking; under heavy load a confirm may be retried.
- Between `expiresAt` and the next sweep, event-service's `availableSeats` may show fewer seats than are
  really free (display only; booking decisions are always made in reservation-service).
- The sweeper is safe to run on several instances: `@Version` lets only one instance change a
  reservation, and the event-service consumer deduplicates on `reservationId:status`.
- Tested in `ReservationHoldExpiryIntegrationTest` and `ReservationTest`.
