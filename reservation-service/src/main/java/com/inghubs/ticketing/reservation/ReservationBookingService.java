package com.inghubs.ticketing.reservation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inghubs.ticketing.common.BusinessConflictException;
import com.inghubs.ticketing.common.ResourceNotFoundException;
import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.events.TicketingEvents.ReservationCreatedPayload;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.ReservationResponse;
import com.inghubs.ticketing.reservation.outbox.OutboxEvent;
import com.inghubs.ticketing.reservation.outbox.OutboxEventRepository;
import jakarta.persistence.OptimisticLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class ReservationBookingService {

    private final EventProjectionRepository eventProjectionRepository;
    private final ReservationRepository reservationRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public ReservationBookingService(EventProjectionRepository eventProjectionRepository,
                                     ReservationRepository reservationRepository,
                                     OutboxEventRepository outboxEventRepository,
                                     ObjectMapper objectMapper) {
        this.eventProjectionRepository = eventProjectionRepository;
        this.reservationRepository = reservationRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Retryable(
            includes = {OptimisticLockingFailureException.class, OptimisticLockException.class},
            maxRetries = 10,
            delay = 15,
            jitter = 10
    )
    @Transactional
    public ReservationResponse bookSeatsAtomic(UUID eventId, UUID userId, String userEmail, int seats) {
        EventProjection event = eventProjectionRepository.findByIdWithOptimisticLock(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));

        if (!event.isPublished()) {
            throw new BusinessConflictException("Cannot reserve seats for an unpublished event.");
        }

        int reservedSeats = reservationRepository.sumActiveSeatsByEventId(eventId);
        int availableSeats = event.getCapacity() - reservedSeats;

        if (seats > availableSeats) {
            throw new BusinessConflictException(
                    "Insufficient seats available. Requested: " + seats + ", Available: " + availableSeats);
        }

        Reservation reservation = new Reservation(eventId, userId, seats);
        Reservation saved = reservationRepository.save(reservation);
        enqueueReservationOutbox(saved, userEmail);
        return ReservationResponse.from(saved);
    }

    public void enqueueReservationOutbox(Reservation reservation, String userEmail) {
        try {
            ReservationCreatedPayload payload = new ReservationCreatedPayload(
                    reservation.getId(),
                    reservation.getEventId(),
                    reservation.getUserId(),
                    userEmail,
                    reservation.getSeats(),
                    reservation.getStatus().name(),
                    Instant.now()
            );
            String json = objectMapper.writeValueAsString(payload);
            outboxEventRepository.save(new OutboxEvent(
                    TicketingEvents.TOPIC_RESERVATION_LIFECYCLE,
                    reservation.getEventId().toString(),
                    json
            ));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize ReservationCreatedPayload", e);
        }
    }
}