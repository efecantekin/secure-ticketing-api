package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.audit.Auditable;
import com.inghubs.ticketing.auth.Role;
import com.inghubs.ticketing.auth.UserPrincipal;
import com.inghubs.ticketing.common.ResourceNotFoundException;
import com.inghubs.ticketing.idempotency.IdempotencyService;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class ReservationService {

    private final ReservationBookingService bookingService;
    private final ReservationRepository reservationRepository;
    private final IdempotencyService idempotencyService;

    public ReservationService(ReservationBookingService bookingService,
                              ReservationRepository reservationRepository,
                              IdempotencyService idempotencyService) {
        this.bookingService = bookingService;
        this.reservationRepository = reservationRepository;
        this.idempotencyService = idempotencyService;
    }

    @Auditable(action = "CREATE_RESERVATION", resourceType = "RESERVATION")
    public ReservationResponse createReservation(UUID eventId,
                                                 String idempotencyKey,
                                                 CreateReservationRequest request,
                                                 UserPrincipal principal) {
        String endpoint = "POST:/api/events/" + eventId + "/reservations:user:" + principal.id();
        return idempotencyService.executeIdempotent(
                idempotencyKey,
                endpoint,
                request,
                ReservationResponse.class,
                () -> bookingService.bookSeatsAtomic(eventId, principal.id(), request.seats())
        );
    }

    @Transactional
    @Auditable(action = "CONFIRM_RESERVATION", resourceType = "RESERVATION")
    public ReservationResponse confirmReservation(UUID reservationId, UserPrincipal principal) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found: " + reservationId));

        verifyOwnershipOrAdmin(reservation, principal);
        reservation.confirm();
        return ReservationResponse.from(reservationRepository.save(reservation));
    }

    @Transactional
    @Auditable(action = "CANCEL_RESERVATION", resourceType = "RESERVATION")
    public ReservationResponse cancelReservation(UUID reservationId, UserPrincipal principal) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found: " + reservationId));

        verifyOwnershipOrAdmin(reservation, principal);
        reservation.cancel();
        return ReservationResponse.from(reservationRepository.save(reservation));
    }

    private void verifyOwnershipOrAdmin(Reservation reservation, UserPrincipal principal) {
        if (!principal.hasRole(Role.ADMIN) && !reservation.getUserId().equals(principal.id())) {
            throw new AccessDeniedException("You can only manage your own reservations.");
        }
    }
}