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
import com.inghubs.ticketing.security.UserPrincipal;
import jakarta.persistence.OptimisticLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * The oversell-critical section. Every operation that can turn free seats into taken seats
 * (booking, and confirming a hold close to its expiry) reads the event projection with
 * {@code OPTIMISTIC_FORCE_INCREMENT}, which bumps its version on commit. Two such transactions
 * that saw the same seat picture cannot both commit: the loser gets an optimistic lock failure
 * and is retried with fresh data. See ADR-003 and ADR-006.
 */
@Service
public class ReservationBookingService {

    private final EventProjectionRepository eventProjectionRepository;
    private final ReservationRepository reservationRepository;
    private final OutboxWriter outboxWriter;
    private final AuditService auditService;
    private final ReservationProperties properties;
    private final Clock clock;

    public ReservationBookingService(EventProjectionRepository eventProjectionRepository,
                                     ReservationRepository reservationRepository,
                                     OutboxWriter outboxWriter,
                                     AuditService auditService,
                                     ReservationProperties properties,
                                     Clock clock) {
        this.eventProjectionRepository = eventProjectionRepository;
        this.reservationRepository = reservationRepository;
        this.outboxWriter = outboxWriter;
        this.auditService = auditService;
        this.properties = properties;
        this.clock = clock;
    }

    @Retryable(
            includes = {OptimisticLockingFailureException.class, OptimisticLockException.class},
            maxRetries = 10,
            delay = 15,
            jitter = 10
    )
    @Transactional
    public ReservationResponse bookSeatsAtomic(UUID eventId, UUID userId, String userEmail, int seats) {
        Instant now = clock.instant();
        EventProjection event = lockEvent(eventId);

        if (!event.isPublished()) {
            throw new BusinessConflictException("Cannot reserve seats for an unpublished event.");
        }
        if (event.hasEnded(now)) {
            throw new BusinessConflictException("Cannot reserve seats for an event that has already ended.");
        }

        int availableSeats = event.getCapacity() - reservationRepository.sumActiveSeatsByEventId(eventId, now);
        if (seats > availableSeats) {
            throw new BusinessConflictException(
                    "Insufficient seats available. Requested: " + seats + ", Available: " + Math.max(0, availableSeats));
        }

        Reservation saved = reservationRepository.save(
                new Reservation(eventId, userId, seats, now, properties.holdDuration()));
        publishLifecycleEvent(saved, userEmail);
        auditService.record(userId, AuditAction.RESERVATION_CREATED, AuditResourceType.RESERVATION, saved.getId());
        return ReservationResponse.from(saved);
    }

    /**
     * Confirms a hold. It takes the same lock as booking: otherwise a confirm that checked
     * "not expired" just before {@code expiresAt} could commit while a concurrent booking,
     * running just after {@code expiresAt}, already counted those seats as free.
     */
    @Retryable(
            includes = {OptimisticLockingFailureException.class, OptimisticLockException.class},
            maxRetries = 10,
            delay = 15,
            jitter = 10
    )
    @Transactional
    public ReservationResponse confirmAtomic(UUID reservationId, UserPrincipal principal) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found: " + reservationId));
        ReservationAccessPolicy.requireOwnerOrAdmin(reservation, principal);

        if (reservation.getStatus() == ReservationStatus.PENDING) {
            lockEvent(reservation.getEventId());
        }
        if (reservation.confirm(clock.instant())) {
            reservationRepository.saveAndFlush(reservation);
            auditService.record(principal.id(), AuditAction.RESERVATION_CONFIRMED,
                    AuditResourceType.RESERVATION, reservationId);
        }
        return ReservationResponse.from(reservation);
    }

    private EventProjection lockEvent(UUID eventId) {
        return eventProjectionRepository.findByIdWithOptimisticLock(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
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
                        Instant.now(clock)
                ));
    }
}
