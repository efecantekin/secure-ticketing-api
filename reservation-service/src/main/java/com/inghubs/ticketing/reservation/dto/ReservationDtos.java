package com.inghubs.ticketing.reservation.dto;

import com.inghubs.ticketing.reservation.Reservation;
import com.inghubs.ticketing.reservation.ReservationStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.UUID;

public final class ReservationDtos {

    public record CreateReservationRequest(
            @Min(1) @Max(20) int seats
    ) {}

    public record ReservationResponse(
            UUID id,
            UUID eventId,
            UUID userId,
            ReservationStatus status,
            int seats,
            Instant createdAt
    ) {
        public static ReservationResponse from(Reservation r) {
            return new ReservationResponse(
                    r.getId(),
                    r.getEventId(),
                    r.getUserId(),
                    r.getStatus(),
                    r.getSeats(),
                    r.getCreatedAt()
            );
        }
    }
}