package com.inghubs.ticketing.event.dto;

import com.inghubs.ticketing.event.Event;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.UUID;

public final class EventDtos {

    public record EventRequest(
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 250) String venue,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt,
            @Min(1) @Max(100_000) int capacity
    ) {}

    public record EventResponse(
            UUID id,
            UUID ownerId,
            String title,
            String venue,
            Instant startsAt,
            Instant endsAt,
            int capacity,
            int availableSeats,
            boolean published,
            Long version
    ) {
        public static EventResponse from(Event event, int reservedSeats) {
            return new EventResponse(
                    event.getId(),
                    event.getOwnerId(),
                    event.getTitle(),
                    event.getVenue(),
                    event.getStartsAt(),
                    event.getEndsAt(),
                    event.getCapacity(),
                    Math.max(0, event.getCapacity() - reservedSeats),
                    event.isPublished(),
                    event.getVersion()
            );
        }
    }
}