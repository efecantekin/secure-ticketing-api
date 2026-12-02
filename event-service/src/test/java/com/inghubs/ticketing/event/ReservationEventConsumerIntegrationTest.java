package com.inghubs.ticketing.event;

import com.inghubs.ticketing.events.TicketingEvents.ReservationCreatedPayload;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The seat projection must stay correct under Kafka's at-least-once delivery. */
@SpringBootTest
@ActiveProfiles("test")
class ReservationEventConsumerIntegrationTest {

    @Autowired
    private ReservationEventConsumer consumer;

    @Autowired
    private EventSeatProjectionRepository projectionRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private final UUID eventId = UUID.randomUUID();

    @Test
    void createdAndCancelledReservationsMoveTheCounter() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        consumer.onReservationEvent(message(first, 3, "PENDING"));
        consumer.onReservationEvent(message(second, 2, "PENDING"));
        consumer.onReservationEvent(message(first, 3, "CANCELLED"));

        assertThat(reservedSeats()).isEqualTo(2);
    }

    @Test
    void redeliveredMessagesAreAppliedOnlyOnce() {
        UUID reservation = UUID.randomUUID();
        String created = message(reservation, 4, "PENDING");
        String cancelled = message(reservation, 4, "CANCELLED");

        consumer.onReservationEvent(created);
        consumer.onReservationEvent(created);
        assertThat(reservedSeats()).isEqualTo(4);

        consumer.onReservationEvent(cancelled);
        consumer.onReservationEvent(cancelled);
        assertThat(reservedSeats()).isZero();
    }

    @Test
    void malformedMessageIsSkippedWithoutBreakingTheConsumer() {
        consumer.onReservationEvent("{ this is not json");
        consumer.onReservationEvent(message(UUID.randomUUID(), 1, "PENDING"));

        assertThat(reservedSeats()).isEqualTo(1);
    }

    @Test
    void unexpectedStatusDoesNotMoveTheCounter() {
        consumer.onReservationEvent(message(UUID.randomUUID(), 2, "PENDING"));
        consumer.onReservationEvent(message(UUID.randomUUID(), 5, "UNKNOWN"));
        consumer.onReservationEvent(message(UUID.randomUUID(), 5, null));

        assertThat(reservedSeats()).isEqualTo(2);
    }

    private int reservedSeats() {
        return projectionRepository.findById(eventId).map(EventSeatProjection::getReservedSeats).orElse(0);
    }

    private String message(UUID reservationId, int seats, String status) {
        return objectMapper.writeValueAsString(new ReservationCreatedPayload(
                reservationId, eventId, UUID.randomUUID(), "c@test.local", seats, status, Instant.now()));
    }
}
