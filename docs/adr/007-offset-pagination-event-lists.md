# ADR-007: Offset pagination for event lists

## Status
Accepted

## Context
`GET /api/events` and `GET /api/events/public` returned every matching event as one JSON array.
The public endpoint needs no token, and rate limiting bounds the number of requests, not their size.
With a few thousand events, each response would be close to 1 MB: the database reads every row,
event-service builds every DTO, and the gateway buffers the whole body in memory before forwarding it.

## Decision
1. **Offset pagination** with `page` (from 0) and `size` (default 20, maximum 100). Values out of range,
   including a `page` whose row offset would overflow an `int`, get 400.
2. **One fixed order: `startsAt`, then `id`.** The order is set in
   [`EventService`](../../event-service/src/main/java/com/inghubs/ticketing/event/EventService.java), not in
   the queries. Clients cannot pass `sort`, so an unknown property cannot cause a 500.
   The `id` tie-breaker keeps events with the same start time in the same order on every request.
3. **A stable response body:** Spring Data's `PagedModel`,
   `{"content": [...], "page": {"size", "number", "totalElements", "totalPages"}}`. Serializing a
   `Page` directly is not a stable format in Spring Data.
4. Seat counts are still loaded for the whole page in one query, so a page needs no extra query per event.

## Alternatives considered
- **Cursor (keyset) pagination** (`?after=<startsAt,id>`). Fast at any depth and immune to rows added
  between requests, but clients cannot jump to page N and the API is harder to use. Better for infinite
  scroll over large data sets.
- **`Slice` without a total.** Saves the `COUNT` query, but clients cannot show the number of pages.
- **Client-controlled sorting.** More flexible, but every sortable field needs an allow-list and an index.
- **A higher size limit or no limit.** Simpler for clients, but keeps the response size unbounded.

## Consequences
- **Breaking change:** both endpoints now return an object instead of an array. The Postman collection
  and the OpenAPI snapshot were updated.
- Each page runs a second `COUNT` query (Spring Data skips it when the first page is not full).
- `OFFSET` gets slower on deep pages, because the database still reads the skipped rows.
- If an event is added or published between two page requests, a row can repeat or be skipped.
  The fixed order prevents shuffling between equal start times, not this; cursor pagination would.
- Tested in `EventApiIntegrationTest` (page bounds, page overlap, default size, 400 cases).
