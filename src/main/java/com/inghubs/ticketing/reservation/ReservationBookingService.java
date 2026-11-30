package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.common.BusinessConflictException;
import com.inghubs.ticketing.common.ResourceNotFoundException;
import com.inghubs.ticketing.event.Event;
import com.inghubs.ticketing.event.EventRepository;
import com.inghubs.ticketing.reservation.dto.ReservationDtos.ReservationResponse;
import jakarta.persistence.OptimisticLockException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class ReservationBookingService {

    private final EventRepository eventRepository;
    private final ReservationRepository reservationRepository;

    public ReservationBookingService(EventRepository eventRepository,
                                     ReservationRepository reservationRepository) {
        this.eventRepository = eventRepository;
        this.reservationRepository = reservationRepository;
    }

    @Retryable(
            includes = {OptimisticLockingFailureException.class, OptimisticLockException.class},
            maxRetries = 10,
            delay = 15,
            jitter = 10
    )
    @Transactional
    public ReservationResponse bookSeatsAtomic(UUID eventId, UUID userId, int seats) {
        Event event = eventRepository.findByIdWithOptimisticLock(eventId)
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
        return ReservationResponse.from(saved);
    }
}