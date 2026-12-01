package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditResourceType;
import com.inghubs.ticketing.audit.AuditService;
import com.inghubs.ticketing.common.ResourceNotFoundException;
import com.inghubs.ticketing.idempotency.IdempotencyService;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.CreateReservationRequest;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.ReservationResponse;
import com.inghubs.ticketing.security.UserPrincipal;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class ReservationService {

    private final ReservationBookingService bookingService;
    private final ReservationRepository reservationRepository;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;

    public ReservationService(ReservationBookingService bookingService,
                              ReservationRepository reservationRepository,
                              IdempotencyService idempotencyService,
                              AuditService auditService) {
        this.bookingService = bookingService;
        this.reservationRepository = reservationRepository;
        this.idempotencyService = idempotencyService;
        this.auditService = auditService;
    }

    /**
     * Creates a PENDING reservation. Not transactional on purpose: the idempotency record is
     * committed in its own transaction before the booking runs, so concurrent duplicates are
     * detected through its unique constraint.
     */
    public ReservationResponse createReservation(UUID eventId,
                                                 String idempotencyKey,
                                                 CreateReservationRequest request,
                                                 UserPrincipal principal) {
        // Keys are scoped per user and event, so two users can never collide on the same key.
        String scope = "POST:/api/events/" + eventId + "/reservations:user:" + principal.id();
        return idempotencyService.executeIdempotent(
                idempotencyKey,
                scope,
                request,
                ReservationResponse.class,
                () -> bookingService.bookSeatsAtomic(eventId, principal.id(), principal.email(), request.seats())
        );
    }

    @Transactional
    public ReservationResponse confirmReservation(UUID reservationId, UserPrincipal principal) {
        Reservation reservation = findOwnedReservation(reservationId, principal);
        if (reservation.confirm()) {
            reservationRepository.saveAndFlush(reservation);
            auditService.record(principal.id(), AuditAction.RESERVATION_CONFIRMED, AuditResourceType.RESERVATION, reservationId);
        }
        return ReservationResponse.from(reservation);
    }

    /** Cancelling is idempotent: seats are released (and the event emitted) only on the first cancel. */
    @Transactional
    public ReservationResponse cancelReservation(UUID reservationId, UserPrincipal principal) {
        Reservation reservation = findOwnedReservation(reservationId, principal);
        if (reservation.cancel()) {
            reservationRepository.saveAndFlush(reservation);
            bookingService.publishLifecycleEvent(reservation, principal.email());
            auditService.record(principal.id(), AuditAction.RESERVATION_CANCELLED, AuditResourceType.RESERVATION, reservationId);
        }
        return ReservationResponse.from(reservation);
    }

    private Reservation findOwnedReservation(UUID reservationId, UserPrincipal principal) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found: " + reservationId));
        if (!principal.isAdmin() && !reservation.isOwnedBy(principal.id())) {
            throw new AccessDeniedException("You can only manage your own reservations.");
        }
        return reservation;
    }
}
