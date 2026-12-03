# ADR-001: Decomposition into microservices with a database per service

## Status
Accepted (supersedes the initial modular monolith)

## Context
Ticket sales are spiky: reservation traffic around an on-sale moment is orders of magnitude higher than
catalog editing or login traffic. In the modular monolith, all three shared one process and one schema,
so a reservation spike consumed the same connection pool and CPU as authentication.

## Decision
Split the system along its bounded contexts:

| Service | Owns | Database |
| :--- | :--- | :--- |
| `auth-service` | users, credentials, refresh tokens | `authdb` |
| `event-service` | events, publishing, `availableSeats` read model | `eventdb` |
| `reservation-service` | reservations, idempotency keys, event projection | `reservationdb` |
| `api-gateway` | routing only (no business logic, no authentication) | none |

Cross-cutting code (JWT validation, security chain, error model, audit log, rate limiter, outbox)
lives in `common-core`, a library rather than a service, so it adds no network hop.

Each service validates JWTs itself (zero trust), so a request that bypasses the gateway is still
authenticated and authorized.

## Alternatives considered
- **Keep the modular monolith.** Simpler to run and fully ACID, and enough for the functional scope.
  Rejected because the main quality goal is isolating the reservation hot path.
- **Shared database across services.** Avoids eventual consistency, but couples schemas and brings
  back the shared connection pool bottleneck.

## Consequences
- Reservations scale independently of catalog and auth.
- Cross-service data becomes eventually consistent (ADR-002). Reservation-service validates against
  its own projection, so booking never needs a synchronous call to event-service.
- A slow service must not tie up the gateway: calls have a 2 s connect and 10 s read timeout, and a
  service that is down or does not answer in time gets 503.
- More moving parts (Kafka, 4 JVMs). Docker Compose, health checks and H2 defaults for local runs keep
  this manageable.
- ArchUnit tests enforce that `common-core` never depends on a service.
