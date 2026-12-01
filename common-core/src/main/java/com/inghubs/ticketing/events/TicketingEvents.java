package com.inghubs.ticketing.events;

import java.time.Instant;
import java.util.UUID;

public final class TicketingEvents {

    private TicketingEvents() {}

    public static final String TOPIC_EVENT_LIFECYCLE = "ticketing.event.lifecycle";
    public static final String TOPIC_RESERVATION_LIFECYCLE = "ticketing.reservation.lifecycle";

    public record EventSyncedPayload(
            UUID eventId,
            UUID ownerId,
            String title,
            String venue,
            Instant startsAt,
            Instant endsAt,
            int capacity,
            boolean published,
            Instant occurredAt
    ) {}

    public record ReservationCreatedPayload(
            UUID reservationId,
            UUID eventId,
            UUID userId,
            String userEmail,
            int seats,
            String status,
            Instant occurredAt
    ) {}
}