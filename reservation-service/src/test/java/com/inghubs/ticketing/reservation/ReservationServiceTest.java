package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditResourceType;
import com.inghubs.ticketing.audit.AuditService;
import com.inghubs.ticketing.idempotency.IdempotencyService;
import com.inghubs.ticketing.security.UserPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReservationServiceTest {

    private final ReservationBookingService bookingService = mock(ReservationBookingService.class);
    private final ReservationRepository repository = mock(ReservationRepository.class);
    private final AuditService auditService = mock(AuditService.class);
    private final ReservationService service = new ReservationService(
            bookingService, repository, mock(IdempotencyService.class), auditService);

    private final UUID ownerId = UUID.randomUUID();
    private final UserPrincipal owner = new UserPrincipal(ownerId, "owner@test.local", "CUSTOMER");
    private final UserPrincipal stranger = new UserPrincipal(UUID.randomUUID(), "x@test.local", "CUSTOMER");
    private final UserPrincipal admin = new UserPrincipal(UUID.randomUUID(), "admin@test.local", "ADMIN");

    @Test
    void cancelEmitsLifecycleEventAndAuditOnlyOnFirstCall() {
        Reservation reservation = stored(new Reservation(UUID.randomUUID(), ownerId, 2));

        service.cancelReservation(reservation.getId(), owner);
        service.cancelReservation(reservation.getId(), owner);

        verify(bookingService, times(1)).publishLifecycleEvent(reservation, owner.email());
        verify(auditService, times(1)).record(ownerId, AuditAction.RESERVATION_CANCELLED,
                AuditResourceType.RESERVATION, reservation.getId());
    }

    @Test
    void confirmTwiceAuditsOnce() {
        Reservation reservation = stored(new Reservation(UUID.randomUUID(), ownerId, 2));

        service.confirmReservation(reservation.getId(), owner);
        service.confirmReservation(reservation.getId(), owner);

        verify(auditService, times(1)).record(any(), any(), any(), any());
    }

    @Test
    void strangerIsDenied() {
        Reservation reservation = stored(new Reservation(UUID.randomUUID(), ownerId, 2));
        UUID id = reservation.getId();

        assertThatThrownBy(() -> service.cancelReservation(id, stranger)).isInstanceOf(AccessDeniedException.class);
        verify(bookingService, never()).publishLifecycleEvent(any(), anyString());
    }

    @Test
    void adminIsAllowed() {
        Reservation reservation = stored(new Reservation(UUID.randomUUID(), ownerId, 2));

        assertThat(service.cancelReservation(reservation.getId(), admin).status())
                .isEqualTo(ReservationStatus.CANCELLED);
    }

    private Reservation stored(Reservation reservation) {
        ReflectionTestUtils.setField(reservation, "id", UUID.randomUUID());
        when(repository.findById(reservation.getId())).thenReturn(Optional.of(reservation));
        return reservation;
    }
}
