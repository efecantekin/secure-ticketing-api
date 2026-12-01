package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.reservation.dto.ReservationDtos.CreateReservationRequest;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.ReservationResponse;
import com.inghubs.ticketing.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api")
@Tag(name = "Reservations", description = "Seat reservations: create (idempotent), confirm, cancel")
public class ReservationController {

    private final ReservationService reservationService;

    public ReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @PostMapping("/events/{id}/reservations")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    @Operation(summary = "Create a PENDING reservation",
            description = "Retrying with the same Idempotency-Key and payload returns the original reservation.")
    public ReservationResponse createReservation(
            @PathVariable("id") UUID eventId,
            @Parameter(description = "Client-generated unique key, for example a UUID (max 128 characters)")
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateReservationRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return reservationService.createReservation(eventId, idempotencyKey, request, principal);
    }

    @PostMapping("/reservations/{id}/confirm")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    @Operation(summary = "Confirm a reservation (its owner or an admin)")
    public ReservationResponse confirmReservation(@PathVariable("id") UUID reservationId,
                                                  @AuthenticationPrincipal UserPrincipal principal) {
        return reservationService.confirmReservation(reservationId, principal);
    }

    @PostMapping("/reservations/{id}/cancel")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    @Operation(summary = "Cancel a reservation and release its seats (its owner or an admin)")
    public ReservationResponse cancelReservation(@PathVariable("id") UUID reservationId,
                                                 @AuthenticationPrincipal UserPrincipal principal) {
        return reservationService.cancelReservation(reservationId, principal);
    }
}
