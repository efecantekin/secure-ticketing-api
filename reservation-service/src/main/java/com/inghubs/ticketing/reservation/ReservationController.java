package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.security.UserPrincipal;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api")
public class ReservationController {

    private final ReservationService reservationService;

    public ReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @PostMapping("/events/{id}/reservations")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    public ReservationResponse createReservation(@PathVariable("id") UUID eventId,
                                                 @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                 @Valid @RequestBody CreateReservationRequest request,
                                                 @AuthenticationPrincipal UserPrincipal principal) {
        return reservationService.createReservation(eventId, idempotencyKey, request, principal);
    }

    @PostMapping("/reservations/{id}/confirm")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    public ReservationResponse confirmReservation(@PathVariable("id") UUID reservationId,
                                                  @AuthenticationPrincipal UserPrincipal principal) {
        return reservationService.confirmReservation(reservationId, principal);
    }

    @PostMapping("/reservations/{id}/cancel")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    public ReservationResponse cancelReservation(@PathVariable("id") UUID reservationId,
                                                 @AuthenticationPrincipal UserPrincipal principal) {
        return reservationService.cancelReservation(reservationId, principal);
    }
}