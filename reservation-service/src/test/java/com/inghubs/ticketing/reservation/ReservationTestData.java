package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.events.TicketingEvents.EventSyncedPayload;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Seeds the local event projection the same way the Kafka consumer does in production. */
@Component
class ReservationTestData {

    private final EventLifecycleConsumer eventLifecycleConsumer;

    ReservationTestData(EventLifecycleConsumer eventLifecycleConsumer) {
        this.eventLifecycleConsumer = eventLifecycleConsumer;
    }

    UUID publishedEvent(int capacity) {
        return event(capacity, true);
    }

    UUID draftEvent(int capacity) {
        return event(capacity, false);
    }

    void changeCapacity(UUID eventId, int capacity) {
        eventLifecycleConsumer.apply(payload(eventId, capacity, true));
    }

    private UUID event(int capacity, boolean published) {
        UUID eventId = UUID.randomUUID();
        eventLifecycleConsumer.apply(payload(eventId, capacity, published));
        return eventId;
    }

    private static EventSyncedPayload payload(UUID eventId, int capacity, boolean published) {
        Instant startsAt = Instant.now().plus(10, ChronoUnit.DAYS);
        return new EventSyncedPayload(eventId, UUID.randomUUID(), "Test Event", "Test Venue",
                startsAt, startsAt.plus(2, ChronoUnit.HOURS), capacity, published, Instant.now());
    }
}
