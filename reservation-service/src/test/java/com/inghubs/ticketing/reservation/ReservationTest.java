package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.common.BusinessConflictException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReservationTest {

    private static final Instant CREATED = Instant.parse("2030-01-01T10:00:00Z");
    private static final Duration HOLD = Duration.ofMinutes(15);
    private static final Instant BEFORE_EXPIRY = CREATED.plus(Duration.ofMinutes(14));
    private static final Instant AT_EXPIRY = CREATED.plus(HOLD);

    private final UUID userId = UUID.randomUUID();
    private final Reservation reservation = new Reservation(UUID.randomUUID(), userId, 2, CREATED, HOLD);

    @Test
    void startsAsPendingWithAHoldDeadline() {
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.PENDING);
        assertThat(reservation.getCreatedAt()).isEqualTo(CREATED);
        assertThat(reservation.getExpiresAt()).isEqualTo(AT_EXPIRY);
    }

    @Test
    void confirmIsIdempotent() {
        assertThat(reservation.confirm(BEFORE_EXPIRY)).isTrue();
        assertThat(reservation.confirm(BEFORE_EXPIRY)).isFalse();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void holdCannotBeConfirmedOnceExpired() {
        assertThatThrownBy(() -> reservation.confirm(AT_EXPIRY))
                .isInstanceOf(BusinessConflictException.class)
                .hasMessageContaining("expired");
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.PENDING);
    }

    @Test
    void holdIsExpiredOnlyWhilePendingAndPastDeadline() {
        assertThat(reservation.isHoldExpired(BEFORE_EXPIRY)).isFalse();
        assertThat(reservation.isHoldExpired(AT_EXPIRY)).isTrue();

        reservation.confirm(BEFORE_EXPIRY);

        assertThat(reservation.isHoldExpired(AT_EXPIRY.plusSeconds(3600))).isFalse();
    }

    @Test
    void expireHoldCancelsAnExpiredPendingReservationOnce() {
        assertThat(reservation.expireHold(BEFORE_EXPIRY)).isFalse();
        assertThat(reservation.expireHold(AT_EXPIRY)).isTrue();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reservation.expireHold(AT_EXPIRY)).isFalse();
    }

    @Test
    void confirmedReservationNeverExpires() {
        reservation.confirm(BEFORE_EXPIRY);

        assertThat(reservation.expireHold(AT_EXPIRY.plusSeconds(3600))).isFalse();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    void pendingAndConfirmedReservationsCanBeCancelledOnce() {
        reservation.confirm(BEFORE_EXPIRY);

        assertThat(reservation.cancel()).isTrue();
        assertThat(reservation.cancel()).isFalse();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
    }

    @Test
    void cancelledReservationCannotBeConfirmed() {
        reservation.cancel();

        assertThatThrownBy(() -> reservation.confirm(BEFORE_EXPIRY)).isInstanceOf(BusinessConflictException.class);
    }

    @Test
    void ownershipIsCheckedByUserId() {
        assertThat(reservation.isOwnedBy(userId)).isTrue();
        assertThat(reservation.isOwnedBy(UUID.randomUUID())).isFalse();
    }
}
