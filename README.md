# Secure Ticketing & Reservation API

![Java](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-4.2-6DB33F?style=for-the-badge&logo=spring-boot&logoColor=white)
![Apache Kafka](https://img.shields.io/badge/Apache_Kafka-3.9_%28KRaft%29-231F20?style=for-the-badge&logo=apachekafka&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?style=for-the-badge&logo=docker&logoColor=white)

An event platform: organizers create and publish events, customers reserve seats.
The non-negotiables are **no overselling**, **idempotent reservation requests**, and
**JWT authentication with role-based authorization**.

The system is split into four Spring Boot 4 services plus a shared library, using one
database per service, a transactional outbox, and Kafka for synchronization between services.

---

## Contents

1. [Quick start](#quick-start)
2. [Seed users](#seed-users)
3. [Architecture](#architecture)
4. [Auth flow (with sample JWT)](#auth-flow)
5. [API reference & OpenAPI](#api-reference)
6. [Consistency: overselling & idempotency](#consistency)
7. [Security controls](#security-controls)
8. [Observability](#observability)
9. [Testing](#testing)
10. [Architecture decisions (ADRs)](#architecture-decisions)

---

## Quick start

### Option A: Docker Compose (full stack: PostgreSQL + Kafka + 4 services)

```bash
docker compose up -d --build
docker compose ps          # the gateway starts once the three backend services are "healthy"
```

The API is served through the gateway at **http://localhost:8080**.

### Option B: Maven (local JVMs, in-memory H2)

Requirements: JDK 21. On Windows, use `.\mvnw.cmd` instead of `./mvnw`.

Kafka is also needed for the full flow: a published event becomes bookable
only after reservation-service receives it through Kafka. Without Kafka, authentication and event
management still work. The Compose broker advertises a container-only address, so for local JVMs
start a standalone broker instead:

```bash
docker run -d --name ticketing-kafka-local -p 9092:9092 apache/kafka:3.9.0
```

Build once, then start each service in its own terminal (`install` is required: the services
resolve `common-core` from the local Maven repository):

```bash
./mvnw clean install                                  # build + all tests + coverage
./mvnw -pl auth-service spring-boot:run               # :8081
./mvnw -pl event-service spring-boot:run              # :8082
./mvnw -pl reservation-service spring-boot:run        # :8083
./mvnw -pl api-gateway spring-boot:run                # :8080
```

With no environment variables set, every service uses an in-memory H2 database and the
development JWT secret.

| Variable | Used by | Default |
| :--- | :--- | :--- |
| `SECURITY_JWT_SECRET` | all services (must be identical) | development key (**override in production**) |
| `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` | auth, event, reservation | in-memory H2 |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | event, reservation | `localhost:9092` |
| `RATE_LIMIT_AUTH_PER_MINUTE` / `RATE_LIMIT_API_PER_MINUTE` | auth, event, reservation | `20` / `300` |
| `RESERVATION_HOLD_DURATION` | reservation | `PT15M` (ISO-8601 duration a PENDING reservation holds its seats) |

---

## Seed users

Created at startup by `auth-service` ([DataSeeder](auth-service/src/main/java/com/inghubs/ticketing/auth/DataSeeder.java)):

| Role | Email | Password |
| :--- | :--- | :--- |
| ADMIN | `admin@inghubs.com` | `Admin123!` |
| ORGANIZER | `organizer@inghubs.com` | `Organizer123!` |
| CUSTOMER | `customer@inghubs.com` | `Customer123!` |

Self-registration can create `CUSTOMER` (default) or `ORGANIZER` accounts. `ADMIN` can never be self-assigned.

---

## Architecture

```mermaid
flowchart LR
    C([Client]) --> GW[api-gateway :8080]
    GW --> AUTH[auth-service :8081]
    GW --> EV[event-service :8082]
    GW --> RES[reservation-service :8083]
    AUTH --- ADB[(authdb)]
    EV --- EDB[(eventdb)]
    RES --- RDB[(reservationdb)]
    EV -- "outbox → ticketing.event.lifecycle" --> K{{Kafka}}
    RES -- "outbox → ticketing.reservation.lifecycle" --> K
    K -- "event projection (capacity, published)" --> RES
    K -- "seat counter (availableSeats)" --> EV
```

| Module | Responsibility |
| :--- | :--- |
| `api-gateway` | Single entry point; routes `/api/**`, sets `X-Forwarded-For`, returns 503 JSON when a service is down or does not answer in time (2 s connect, 10 s read). Does **not** authenticate (each service does: zero trust). |
| `auth-service` | Users, BCrypt hashing, login, JWT issuing, refresh-token rotation, seed data. |
| `event-service` | Event CRUD, publish, owner/admin rules, public discovery, `availableSeats` read model. |
| `reservation-service` | Reservations, the oversell-critical section, `Idempotency-Key` handling, confirm and cancel. |
| `common-core` | Shared JWT validation, stateless security chain, error model, audit log, rate limiter, outbox, OpenAPI config. |

**Layering inside each service:** `Controller` (HTTP and `@PreAuthorize`) → `Service` (transactions
and business rules) → `Repository` (JPA). Domain rules live on entities (`Reservation.confirm/cancel`,
`Event.publish`). ArchUnit tests enforce that controllers never touch repositories, that services never
depend on controllers, and that the shared module never depends on a service.

**Exception model:** every service error, including 401, 403 and 429 produced by filters, uses one JSON shape:

```json
{
  "timestamp": "2026-12-01T10:15:30Z",
  "status": 409,
  "error": "Conflict",
  "message": "Insufficient seats available. Requested: 4, Available: 3",
  "path": "/api/events/7b1e.../reservations",
  "validationErrors": null
}
```

| Status | Cause |
| :--- | :--- |
| 400 | Bean validation (`validationErrors` filled), malformed JSON, missing `Idempotency-Key`, bad parameter |
| 401 | Missing, invalid, expired or wrong-type token; wrong credentials |
| 403 | Authenticated, but wrong role or not the owner |
| 404 | Unknown event or reservation |
| 409 | Business rule (sold out, unpublished, already published, cancelled reservation) or concurrent update |
| 429 | Rate limit exceeded (`Retry-After` header set) |
| 500 | Unexpected; logged server-side, no details leaked |
| 503 | Returned by the gateway when a service is unreachable or times out (same fields, without `validationErrors`) |

---

## Auth flow

```mermaid
sequenceDiagram
    participant C as Client
    participant A as auth-service
    participant S as event / reservation service
    C->>A: POST /api/auth/login {email, password}
    A->>A: BCrypt verify, audit LOGIN_SUCCEEDED / LOGIN_FAILED
    A-->>C: accessToken (15 min) + refreshToken (7 days, stored server-side)
    C->>S: Authorization: Bearer <accessToken>
    S->>S: verify HS384 signature + exp + type=ACCESS locally (no call to auth)
    S-->>C: 200 / 403 (role or ownership)
    C->>A: POST /api/auth/refresh {refreshToken}
    A->>A: verify type=REFRESH, not revoked → revoke it (rotation)
    A-->>C: new accessToken + new refreshToken
```

**Sample access token** (signed with the development secret; decode it at jwt.io):

```
eyJhbGciOiJIUzM4NCJ9.eyJzdWIiOiIzZjFjMmE5ZS04YjdkLTRjNmUtOWExZi0yYjNjNGQ1ZTZmNzAiLCJlbWFpbCI6Im9yZ2FuaXplckBpbmdodWJzLmNvbSIsInJvbGVzIjpbIk9SR0FOSVpFUiJdLCJ0eXBlIjoiQUNDRVNTIiwiaWF0IjoxNzk2MTEyMDAwLCJleHAiOjE3OTYxMTI5MDB9.i6svc4w4bI_v-8xxGEiJxzPCJbm-sB_MltOlNaBUT8a_AHwpVjc0DrbuQS0bmnA0
```

```json
// header
{ "alg": "HS384" }
// payload
{
  "sub": "3f1c2a9e-8b7d-4c6e-9a1f-2b3c4d5e6f70",
  "email": "organizer@inghubs.com",
  "roles": ["ORGANIZER"],
  "type": "ACCESS",
  "iat": 1796112000,
  "exp": 1796112900
}
```

A refresh token carries only `sub`, a unique `jti` and `"type": "REFRESH"`. Services reject it as a
bearer token, and `/refresh` rejects access tokens, so the two token kinds cannot be swapped.

```bash
# Login
curl -s -X POST localhost:8080/api/auth/login -H 'Content-Type: application/json' \
     -d '{"email":"organizer@inghubs.com","password":"Organizer123!"}'

# Register (role is optional: CUSTOMER by default, ORGANIZER allowed, ADMIN ignored)
curl -s -X POST localhost:8080/api/auth/register -H 'Content-Type: application/json' \
     -d '{"email":"new@example.com","password":"Str0ngPass!","role":"ORGANIZER"}'

# Refresh (rotates: the old refresh token is revoked)
curl -s -X POST localhost:8080/api/auth/refresh -H 'Content-Type: application/json' \
     -d '{"refreshToken":"<refreshToken>"}'
```

---

## API reference

All endpoints are reached through `http://localhost:8080`.

| Method & path | Who | Notes |
| :--- | :--- | :--- |
| `POST /api/auth/register` | public | 201 + tokens; 409 for a duplicate email |
| `POST /api/auth/login` | public | 401 for wrong credentials (same message whether or not the email exists) |
| `POST /api/auth/refresh` | public | rotation; a reused refresh token gets 401 |
| `POST /api/events` | ORGANIZER, ADMIN | creates a **draft** owned by the caller |
| `PUT /api/events/{id}` | owner ORGANIZER, ADMIN | capacity cannot drop below reserved seats (409) |
| `POST /api/events/{id}/publish` | owner ORGANIZER, ADMIN | one-way; publishing twice gets 409 |
| `GET /api/events?ownerId=&page=&size=` | authenticated | ADMIN sees all; others see published events plus their own drafts; paged |
| `GET /api/events/public?from=&to=&q=&page=&size=` | public | published only; ISO-8601 instants; `q` matches title or venue; paged |
| `POST /api/events/{id}/reservations` | CUSTOMER, ADMIN | **`Idempotency-Key` header required**; creates a `PENDING` reservation that holds its seats until `expiresAt` (15 min) |
| `POST /api/reservations/{id}/confirm` | reservation owner, ADMIN | `PENDING → CONFIRMED` before `expiresAt` (409 afterwards); idempotent |
| `POST /api/reservations/{id}/cancel` | reservation owner, ADMIN | releases seats; idempotent (seats are released once) |

Paged lists return `{"content": [...], "page": {"size", "number", "totalElements", "totalPages"}}`, ordered by
start time. `page` starts at 0; `size` is 1-100 (default 20); values out of range get 400.

**OpenAPI / Swagger UI** (each service documents its own endpoints; "Authorize" accepts the bearer token):

| Service | Swagger UI | OpenAPI JSON |
| :--- | :--- | :--- |
| auth | http://localhost:8081/swagger-ui.html | http://localhost:8081/v3/api-docs |
| event | http://localhost:8082/swagger-ui.html | http://localhost:8082/v3/api-docs |
| reservation | http://localhost:8083/swagger-ui.html | http://localhost:8083/v3/api-docs |

Static snapshots of the specs are committed in [docs/openapi/](docs/openapi/). A Postman collection
is in [postman/](postman/).

---

## Consistency

### No overselling (ADR-003)

```text
BEGIN
  SELECT event_projection WITH OPTIMISTIC_FORCE_INCREMENT   -- version bumped at commit
  reserved = SUM(seats) WHERE status = CONFIRMED
                          OR (status = PENDING AND expires_at > now)
  if requested > capacity - reserved → 409
  INSERT reservation (expires_at = now + 15 min), INSERT outbox row, INSERT audit row
COMMIT  -- two transactions that counted the same free seats cannot both commit
```

The losing transaction gets an optimistic lock failure and is retried (`@Retryable`, up to 10 times
with jitter), recounting with fresh data. No row lock is held while the request runs.

*Verified:* 40 threads racing for 10 seats sell exactly 10. With the lock removed, both
overselling tests fail; the multi-seat test (20 threads × 3 seats) sells 60 seats instead of 9, so the
tests genuinely detect overselling.

### No seat is held forever (ADR-006)

A `PENDING` reservation is a **hold**: it must be confirmed before `expiresAt` (returned in the response).

- **Seats are released at `expiresAt`, immediately.** The seat count above ignores expired holds,
  so new bookings can take those seats without waiting for any background job.
- **An expired hold cannot be confirmed** (409): its seats may already belong to someone else.
  Confirm takes the same projection lock as booking, so a confirm just before the deadline and a
  booking just after it cannot both succeed.
- **A sweeper** (`ReservationHoldExpiryJob`, every 30 s) marks expired holds `CANCELLED`, emits the
  lifecycle event (so event-service's `availableSeats` goes back up) and audits `RESERVATION_EXPIRED`
  with actor `SYSTEM`. It is safe to run on several instances (`@Version` + idempotent consumer).
- Confirmed reservations never expire.

### Idempotent reservations (ADR-004)

- The key is scoped to **user + event**, so two users cannot collide on a key.
- The key is claimed in its own committed transaction; a unique constraint lets exactly one of
  several concurrent duplicates win.
- Same key and same payload: the stored response is replayed and no new reservation is created.
- Same key and a different payload: **409**. Duplicate while the original is still running: **409**.
- If the original request failed, the key is released so the client can retry with the same key.
  Known limitation: if a commit succeeds but its result is lost (for example, the database connection
  drops), the key is released as well and a retry could book twice.
- Keys expire after 24 h (`app.idempotency.ttl-hours`).

### Cross-service consistency (ADR-002)

Every state change and its domain event are committed in **one local transaction** (transactional
outbox), then relayed to Kafka (at-least-once, ordered per event id). Consumers are idempotent:
the event projection is a full-state upsert, and the seat counter deduplicates on
`reservationId:status`. Reservation-service validates against its **own** projection, so booking
never needs a synchronous call to event-service.

---

## Security controls

| Control | Implementation |
| :--- | :--- |
| Password storage | BCrypt (cost 12). A dummy hash comparison on unknown emails prevents user enumeration by timing. |
| Tokens | HS384 JWT; 15 min access token; 7-day refresh token stored server-side, rotated on use; `type` claim enforced on both sides. |
| Authorization | URL rules plus method security (`@PreAuthorize`); ownership checks for events (`@eventSecurity.isOwner`) and reservations. |
| Draft confidentiality | Drafts are visible only to their owner and admins. |
| Rate limiting | Token bucket per client IP: 20/min on `/api/auth/**` (brute-force protection), 300/min on other `/api/**` routes. Returns 429 with `Retry-After` and `X-RateLimit-*` headers. |
| Audit log | `audit_logs` (actorId, action, resourceType, resourceId, ip, userAgent, createdAt) for register, login success/failure, refresh, event create/update/publish, reservation create/confirm/cancel/expire. Business actions are audited in their own transaction, so a rolled-back action leaves no audit row; login attempts are recorded separately, so failures are kept. |
| Transport & headers | Stateless (no session); CSRF is disabled because tokens travel in a header, not a cookie. |
| Containers | Runtime images run as a non-root user. |

---

## Observability

- **Actuator** on every service: `/actuator/health` (with liveness/readiness probes), `/actuator/info`, `/actuator/metrics`.
  Health and info are public. Metrics require authentication on auth, event and reservation; the gateway
  has no security layer, so its own metrics are public. The Docker Compose health checks of the three
  backend services use `/actuator/health`.
- **Structured errors** with request path; unexpected errors are logged with a stack trace.
- **Audit trail** in each service's database.

---

## Testing

```bash
./mvnw clean verify          # 151 tests; JaCoCo reports in <module>/target/site/jacoco/index.html
```

Line coverage: auth 96%, event 96%, reservation 90%, gateway 70%, **82% overall**. JaCoCo counts each module
separately, so shared code exercised only by service tests (error handler, outbox) does not count
toward `common-core`'s own 59%.

| Kind | Where | What |
| :--- | :--- | :--- |
| Unit | `TokenBucketTest`, `RateLimitFilterTest`, `JwtTokenValidatorTest`, `AuthServiceTest`, `ReservationTest`, `EventTest`, `ReservationServiceTest`, ... | Domain rules, token validation (expired, forged, wrong type), rate-limit maths, auth rules |
| Integration (H2) | `AuthApiIntegrationTest`, `EventApiIntegrationTest`, `ReservationApiIntegrationTest` | Full HTTP + security chain + JPA, outbox and audit side effects |
| Concurrency | `ReservationConcurrencyIntegrationTest` | 40 threads / 10 seats; multi-seat requests; 15 concurrent duplicates sharing one `Idempotency-Key` |
| Hold expiry | `ReservationHoldExpiryIntegrationTest`, `ReservationTest` | Expired holds free seats immediately, cannot be confirmed, are swept once with an event and an audit row; confirmed reservations never expire |
| Security / RBAC | in the integration tests | 401 vs 403, role matrix, ownership, refresh token used as access token, brute-force 429 |
| Messaging | `ReservationEventConsumerIntegrationTest` | Redelivered Kafka messages are applied once; poison message is skipped |
| Architecture | `*ArchitectureTest` (ArchUnit) | Layering, shared module independence, constructor injection only |
| Load | [`load-test/k6-spike-test.js`](load-test/k6-spike-test.js) | Spike test against the running stack |

---

## Architecture decisions

| ADR | Decision |
| :--- | :--- |
| [001](docs/adr/001-microservices-decomposition.md) | Microservices with a database per service |
| [002](docs/adr/002-transactional-outbox-kafka.md) | Transactional outbox + idempotent consumers |
| [003](docs/adr/003-optimistic-locking-concurrency.md) | Optimistic force-increment locking + retry for overselling |
| [004](docs/adr/004-distributed-idempotency.md) | Idempotency-Key semantics |
| [005](docs/adr/005-security-rate-limiting-audit.md) | Stateless JWT, rate limiting and audit logging |
| [006](docs/adr/006-reservation-hold-expiry.md) | PENDING reservations are time-limited holds |
| [007](docs/adr/007-offset-pagination-event-lists.md) | Offset pagination with a fixed order for event lists |

### Known trade-offs

- **Eventual consistency between services.** A newly published event becomes bookable once its
  Kafka message is consumed (normally well under a second). `availableSeats` in event-service is a
  read model and may lag briefly; the authoritative check always happens in reservation-service.
- **In-memory rate limiting** is per instance. With several replicas, move the buckets to Redis.
- **Compose publishes service ports 8081-8083** for Swagger UI. `X-Forwarded-For` is only trustworthy
  when services are reached through the gateway, so do not publish these ports outside local development.
- **One shared HMAC secret.** Simple to operate; an asymmetric key pair (RS256 + JWKS) would let
  services verify tokens without being able to sign them.
- **No migration tool.** `ddl-auto: update` creates the schema to keep setup to one command. Production
  needs versioned, reviewed migrations (Flyway or Liquibase).
- **No circuit breaker.** The gateway bounds slow calls with timeouts only; under production load, add a
  circuit breaker (Resilience4j) or use Spring Cloud Gateway.
- **No correlation ID or distributed tracing.** Production would propagate a trace context over HTTP and
  Kafka headers (Micrometer Tracing / OpenTelemetry).
- **Tests run on H2**, which the brief asks for. Locking can differ on PostgreSQL, so production CI would
  also run the concurrency tests on PostgreSQL with Testcontainers.

---

## Tech stack

Java 21 · Spring Boot 4.2 (Web MVC, Security, Data JPA, Validation, Actuator) · Spring Framework
`@Retryable` · Spring Kafka · JJWT 0.12 · springdoc-openapi 3 · PostgreSQL 16 / H2 · Apache Kafka 3.9
(KRaft) · JUnit 5, Mockito, AssertJ, ArchUnit, JaCoCo · k6 · Docker Compose
