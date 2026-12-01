package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditResourceType;
import com.inghubs.ticketing.audit.AuditService;
import com.inghubs.ticketing.common.BusinessConflictException;
import com.inghubs.ticketing.common.ResourceNotFoundException;
import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.events.TicketingEvents.ReservationCreatedPayload;
import com.inghubs.ticketing.outbox.OutboxWriter;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.ReservationResponse;
import jakarta.persistence.OptimisticLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * The oversell-critical section. Reading the event projection with
 * {@code OPTIMISTIC_FORCE_INCREMENT} bumps its version on commit, so two transactions
 * that both counted the same free seats cannot both commit: the loser gets an optimistic
 * lock failure and is retried with a fresh count. See ADR-003.
 */
@Service
public class ReservationBookingService {

    private final EventProjectionRepository eventProjectionRepository;
    private final ReservationRepository reservationRepository;
    private final OutboxWriter outboxWriter;
    private final AuditService auditService;

    public ReservationBookingService(EventProjectionRepository eventProjectionRepository,
                                     ReservationRepository reservationRepository,
                                     OutboxWriter outboxWriter,
                                     AuditService auditService) {
        this.eventProjectionRepository = eventProjectionRepository;
        this.reservationRepository = reservationRepository;
        this.outboxWriter = outboxWriter;
        this.auditService = auditService;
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

        int availableSeats = event.getCapacity() - reservationRepository.sumActiveSeatsByEventId(eventId);
        if (seats > availableSeats) {
            throw new BusinessConflictException(
                    "Insufficient seats available. Requested: " + seats + ", Available: " + Math.max(0, availableSeats));
        }

        Reservation saved = reservationRepository.save(new Reservation(eventId, userId, seats));
        publishLifecycleEvent(saved, userEmail);
        auditService.record(userId, AuditAction.RESERVATION_CREATED, AuditResourceType.RESERVATION, saved.getId());
        return ReservationResponse.from(saved);
    }

    /** Must be called inside the transaction that changed the reservation. */
    void publishLifecycleEvent(Reservation reservation, String userEmail) {
        outboxWriter.enqueue(TicketingEvents.TOPIC_RESERVATION_LIFECYCLE, reservation.getEventId(),
                new ReservationCreatedPayload(
                        reservation.getId(),
                        reservation.getEventId(),
                        reservation.getUserId(),
                        userEmail,
                        reservation.getSeats(),
                        reservation.getStatus().name(),
                        Instant.now()
                ));
    }
}
