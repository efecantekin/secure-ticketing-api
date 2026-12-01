package com.inghubs.ticketing.event;

import com.inghubs.ticketing.common.BusinessConflictException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventTest {

    private final UUID ownerId = UUID.randomUUID();
    private final Event event = new Event(ownerId, "Title", "Venue",
            Instant.parse("2030-01-01T18:00:00Z"), Instant.parse("2030-01-01T21:00:00Z"), 100);

    @Test
    void newEventIsADraft() {
        assertThat(event.isPublished()).isFalse();
    }

    @Test
    void publishIsOneWay() {
        event.publish();

        assertThat(event.isPublished()).isTrue();
        assertThatThrownBy(event::publish).isInstanceOf(BusinessConflictException.class);
    }

    @Test
    void ownershipIsCheckedById() {
        assertThat(event.isOwnedBy(ownerId)).isTrue();
        assertThat(event.isOwnedBy(UUID.randomUUID())).isFalse();
    }

    @Test
    void seatProjectionNeverGoesNegative() {
        EventSeatProjection projection = new EventSeatProjection(UUID.randomUUID(), 2);

        projection.addReservedSeats(-5);

        assertThat(projection.getReservedSeats()).isZero();
    }
}
