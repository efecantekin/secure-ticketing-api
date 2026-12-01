package com.inghubs.ticketing.reservation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface ReservationRepository extends JpaRepository<Reservation, UUID> {

    /** Seats held by PENDING and CONFIRMED reservations; cancelled ones release their seats. */
    @Query("""
            SELECT COALESCE(SUM(r.seats), 0)
            FROM Reservation r
            WHERE r.eventId = :eventId
              AND r.status IN (com.inghubs.ticketing.reservation.ReservationStatus.PENDING,
                               com.inghubs.ticketing.reservation.ReservationStatus.CONFIRMED)
            """)
    int sumActiveSeatsByEventId(@Param("eventId") UUID eventId);
}
