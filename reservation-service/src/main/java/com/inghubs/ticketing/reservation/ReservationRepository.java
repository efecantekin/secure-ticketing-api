package com.inghubs.ticketing.reservation;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReservationRepository extends JpaRepository<Reservation, UUID> {

    /**
     * Seats that currently count against capacity: CONFIRMED reservations plus PENDING ones
     * whose hold has not expired. Expired holds free their seats immediately, without
     * waiting for the sweeper.
     */
    @Query("""
            SELECT COALESCE(SUM(r.seats), 0)
            FROM Reservation r
            WHERE r.eventId = :eventId
              AND (r.status = com.inghubs.ticketing.reservation.ReservationStatus.CONFIRMED
                   OR (r.status = com.inghubs.ticketing.reservation.ReservationStatus.PENDING
                       AND r.expiresAt > :now))
            """)
    int sumActiveSeatsByEventId(@Param("eventId") UUID eventId, @Param("now") Instant now);

    /** Oldest expired holds first, in bounded batches. */
    @Query("""
            SELECT r.id FROM Reservation r
            WHERE r.status = com.inghubs.ticketing.reservation.ReservationStatus.PENDING
              AND r.expiresAt <= :now
            ORDER BY r.expiresAt ASC
            """)
    List<UUID> findExpiredHoldIds(@Param("now") Instant now, Limit limit);
}
