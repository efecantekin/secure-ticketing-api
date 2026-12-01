package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.events.TicketingEvents.EventSyncedPayload;
import org.springframework.stereotype.Component;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Seeds the local event projection the same way the Kafka consumer does in production. */
@Component
class ReservationTestData {

    private final EventLifecycleConsumer eventLifecycleConsumer;
    private final ReservationRepository reservationRepository;

    ReservationTestData(EventLifecycleConsumer eventLifecycleConsumer, ReservationRepository reservationRepository) {
        this.eventLifecycleConsumer = eventLifecycleConsumer;
        this.reservationRepository = reservationRepository;
    }

    /** Moves a reservation's hold deadline into the past, as if its hold time had run out. */
    void expireHold(UUID reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId).orElseThrow();
        ReflectionTestUtils.setField(reservation, "expiresAt", Instant.now().minusSeconds(1));
        reservationRepository.saveAndFlush(reservation);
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

    UUID pastEvent(int capacity) {
        UUID eventId = UUID.randomUUID();
        Instant startsAt = Instant.now().minus(2, ChronoUnit.DAYS);
        eventLifecycleConsumer.apply(new EventSyncedPayload(eventId, UUID.randomUUID(), "Past Event", "Test Venue",
                startsAt, startsAt.plus(2, ChronoUnit.HOURS), capacity, true, Instant.now()));
        return eventId;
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
