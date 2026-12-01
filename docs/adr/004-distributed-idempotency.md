# ADR-004: Distributed Idempotency via SHA-256 and Isolated Transactions

## Status
Accepted

## Context
Client retries or network timeouts on `POST /api/events/{id}/reservations` can trigger duplicate reservations if not guarded.

## Decision
Require an `Idempotency-Key` header, store SHA-256 request/response hashes and serialized JSON responses in PostgreSQL (`TEXT`) using `PROPAGATION_REQUIRES_NEW` transactions.

## Consequences
- Identical retries safely return the original `201` response without re-executing seat allocation.
- Reusing a key with a modified payload is rejected with a conflict error.