# Secure Ticketing API — Event-Driven Microservices Architecture

![Java](https://img.shields.io/badge/Java-21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-4-6DB33F?style=for-the-badge&logo=spring-boot&logoColor=white)
![Spring Cloud Gateway](https://img.shields.io/badge/Spring_Cloud-Gateway-6DB33F?style=for-the-badge&logo=spring&logoColor=white)
![Apache Kafka](https://img.shields.io/badge/Apache_Kafka-4.x_(KRaft)-231F20?style=for-the-badge&logo=apache-kafka&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?style=for-the-badge&logo=docker&logoColor=white)

High-concurrency, fault-tolerant event ticketing platform built with **Spring Boot 4**, **Spring Cloud Gateway**, **Apache Kafka (KRaft)**, and **PostgreSQL**, refactored from a modular monolith into isolated microservices.

---

## Architecture Overview

The system follows a **Database-per-Service** and **Transactional Outbox** pattern to guarantee eventual consistency, zero overbooking under high concurrency, and strict idempotency across distributed boundaries.

### Service Topology & Request Flow

1. **Client -> `api-gateway` (Port `8080`):** Single entry point routing all `/api/**` REST traffic to downstream microservices.
2. **`auth-service` (Port `8081` / `authdb`):** Handles user registration, login, refresh token rotation, JWT signing (`ROLE_CUSTOMER`, `ROLE_ORGANIZER`, `ROLE_ADMIN`), and startup `DataSeeder`.
3. **`event-service` (Port `8082` / `eventdb`):** Manages event creation, publishing, public catalog search, and local seat capacity projections (`availableSeats`).
4. **`reservation-service` (Port `8083` / `reservationdb`):** Executes idempotent seat reservations, confirmations, cancellations, optimistic concurrency control, and transactional outbox event persistence.
5. **Apache Kafka (KRaft Mode):** Streams `ticketing.event.lifecycle` and `ticketing.reservation.lifecycle` events asynchronously between `event-service` and `reservation-service`.
6. **`common-core`:** Shared library containing `JwtTokenValidator`, `JwtAuthenticationFilter`, `UserPrincipal`, shared event DTOs (`TicketingEvents`), and unified exception models.

---

## Core Engineering Patterns

- **Zero-Overbooking Concurrency Control (`Optimistic Locking` + `@Retryable`):**
  Locks the local `EventProjection` version (`OPTIMISTIC_FORCE_INCREMENT`) and retries transient `OptimisticLockingFailureException` conflicts with jittered backoff before enforcing strict seat bounds.
- **Distributed Idempotency (`Idempotency-Key`):**
  Every `POST /api/events/{id}/reservations` call requires an `Idempotency-Key` header, persisted in isolated `REQUIRES_NEW` transactions with SHA-256 request/response payload hashing in PostgreSQL (`TEXT`).
- **Transactional Outbox & Eventual Consistency:**
  Domain state changes and outbox rows are committed atomically within the same local database transaction, then relayed to Kafka to synchronize seat counts on creation, confirmation, and cancellation.
- **Stateless JWT & RBAC Enforcement:**
  `auth-service` issues signed JWTs; downstream services validate signatures independently via `common-core` and enforce method-level `@PreAuthorize` rules.

---

## Quick Start (Docker Compose)

### 1. Build and Start All Containers

```bash
docker compose up -d --build
```

Verify that all 6 containers (`api-gateway`, `auth-service`, `event-service`, `reservation-service`, `kafka`, `postgres`) are up:

```bash
docker compose ps
```

### 2. Default Seeded Accounts

| Role | Email | Password |
| :--- | :--- | :--- |
| **Organizer** | `organizer@inghubs.com` | `Organizer123!` |
| **Customer** | `customer@inghubs.com` | `Customer123!` |

---

## API Endpoints Reference

All requests are routed through the API Gateway at `http://localhost:8080`.

### Authentication (`/api/auth`)
- `POST /api/auth/register` — Register a new user
- `POST /api/auth/login` — Authenticate and receive `accessToken` + `refreshToken`
- `POST /api/auth/refresh` — Rotate access and refresh tokens

### Events (`/api/events`)
- `GET /api/events/public` — List and filter published events (`?query=&from=&to=`)
- `POST /api/events` — Create a draft event *(Requires `ORGANIZER` or `ADMIN`)*
- `POST /api/events/{id}/publish` — Publish an event and broadcast lifecycle event to Kafka *(Requires `ORGANIZER` or `ADMIN`)*

### Reservations (`/api/events/{id}/reservations` & `/api/reservations`)
- `POST /api/events/{id}/reservations` — Reserve seats *(Requires `CUSTOMER` or `ADMIN` + `Idempotency-Key` header)*
- `POST /api/reservations/{id}/confirm` — Confirm a pending reservation
- `POST /api/reservations/{id}/cancel` — Cancel a reservation and release seats back to the event pool via Kafka

---

## End-to-End Verification Script (PowerShell)

```powershell
$gateway = "http://localhost:8080"

# 1. Authenticate Organizer & Customer
$orgLogin = Invoke-RestMethod -Uri "$gateway/api/auth/login" -Method Post -ContentType "application/json" -Body '{"email":"organizer@inghubs.com","password":"Organizer123!"}'
$orgHeaders = @{ Authorization = "Bearer $($orgLogin.accessToken)" }

$custLogin = Invoke-RestMethod -Uri "$gateway/api/auth/login" -Method Post -ContentType "application/json" -Body '{"email":"customer@inghubs.com","password":"Customer123!"}'
$authHeader = @{ Authorization = "Bearer $($custLogin.accessToken)" }

# 2. Create & Publish Event (Capacity: 10)
$eventBody = @{
    title    = "ING Hubs Tech Summit 2026"
    venue    = "Istanbul Congress Center"
    startsAt = (Get-Date).ToUniversalTime().AddDays(10).ToString("yyyy-MM-ddTHH:mm:ssZ")
    endsAt   = (Get-Date).ToUniversalTime().AddDays(10).AddHours(4).ToString("yyyy-MM-ddTHH:mm:ssZ")
    capacity = 10
} | ConvertTo-Json

$ev = Invoke-RestMethod -Uri "$gateway/api/events" -Method Post -Headers $orgHeaders -ContentType "application/json" -Body $eventBody
Invoke-RestMethod -Uri "$gateway/api/events/$($ev.id)/publish" -Method Post -Headers $orgHeaders | Out-Null
Start-Sleep -Seconds 2

# 3. Reserve 4 Seats (Idempotent) & Confirm
$idemHeaders = @{
    Authorization     = "Bearer $($custLogin.accessToken)"
    "Idempotency-Key" = [guid]::NewGuid().ToString()
}
$res1 = Invoke-RestMethod -Uri "$gateway/api/events/$($ev.id)/reservations" -Method Post -Headers $idemHeaders -ContentType "application/json" -Body '{"seats":4}'
$res2 = Invoke-RestMethod -Uri "$gateway/api/events/$($ev.id)/reservations" -Method Post -Headers $idemHeaders -ContentType "application/json" -Body '{"seats":4}'
Write-Host "Idempotency Verified (Same ID): $($res1.id -eq $res2.id)"

Invoke-RestMethod -Uri "$gateway/api/reservations/$($res1.id)/confirm" -Method Post -Headers $authHeader | Out-Null
Start-Sleep -Seconds 2

$mid = (Invoke-RestMethod -Uri "$gateway/api/events/public" -Method Get) | Where-Object { $_.id -eq $ev.id }
Write-Host "After Confirmation -> Capacity: $($mid.capacity) | AvailableSeats: $($mid.availableSeats)"

# 4. Cancel Reservation & Verify Seat Recovery
Invoke-RestMethod -Uri "$gateway/api/reservations/$($res1.id)/cancel" -Method Post -Headers $authHeader | Out-Null
Start-Sleep -Seconds 2

$final = (Invoke-RestMethod -Uri "$gateway/api/events/public" -Method Get) | Where-Object { $_.id -eq $ev.id }
Write-Host "After Cancellation -> Capacity: $($final.capacity) | AvailableSeats: $($final.availableSeats)"
```

---

## Tech Stack

- **Language & Framework:** Java 21, Spring Boot 4, Spring Cloud Gateway, Spring Security, Spring Data JPA, Spring Retry (`@Retryable`)
- **Messaging & Streaming:** Apache Kafka 4.x (KRaft mode — ZooKeeper-free)
- **Database:** PostgreSQL 16 (`authdb`, `eventdb`, `reservationdb`)
- **Build & Containerization:** Maven Multi-Module, Multi-Stage Docker Builds, Docker Compose