package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.common.BusinessConflictException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReservationTest {

    private final UUID userId = UUID.randomUUID();
    private final Reservation reservation = new Reservation(UUID.randomUUID(), userId, 2);

    @Test
    void startsAsPending() {
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.PENDING);
        assertThat(reservation.getCreatedAt()).isNotNull();
    }

    @Test
    void confirmIsIdempotent() {
        assertThat(reservation.confirm()).isTrue();
        assertThat(reservation.confirm()).isFalse();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void pendingAndConfirmedReservationsCanBeCancelledOnce() {
        reservation.confirm();

        assertThat(reservation.cancel()).isTrue();
        assertThat(reservation.cancel()).isFalse();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
    }

    @Test
    void cancelledReservationCannotBeConfirmed() {
        reservation.cancel();

        assertThatThrownBy(reservation::confirm).isInstanceOf(BusinessConflictException.class);
    }

    @Test
    void ownershipIsCheckedByUserId() {
        assertThat(reservation.isOwnedBy(userId)).isTrue();
        assertThat(reservation.isOwnedBy(UUID.randomUUID())).isFalse();
    }
}
