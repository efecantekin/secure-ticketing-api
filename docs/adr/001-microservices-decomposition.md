# ADR-001: Decomposition into Event-Driven Microservices

## Status
Accepted

## Context
The initial modular monolith coupled authentication, event catalog management, and high-concurrency seat reservations in a single deployable unit and shared database schema.

## Decision
Decompose the system into `api-gateway`, `auth-service`, `event-service`, and `reservation-service` with a shared `common-core` library and isolated PostgreSQL databases (`authdb`, `eventdb`, `reservationdb`).

## Consequences
- Independent scaling for reservation spikes without impacting catalog browsing or authentication.
- Cross-service state synchronization moves from ACID joins to asynchronous eventual consistency via Kafka.