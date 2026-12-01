package com.inghubs.ticketing.reservation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ReservationRepository extends JpaRepository<Reservation, UUID> {

    List<Reservation> findByUserIdOrderByCreatedAtDesc(UUID customerId);

    @Query("""
            SELECT COALESCE(SUM(r.seats), 0)
            FROM Reservation r
            WHERE r.eventId = :eventId
              AND r.status IN ('PENDING', 'CONFIRMED')
            """)
    int sumActiveSeatsByEventId(@Param("eventId") UUID eventId);

        default int countReservedSeats(UUID eventId) {
        return sumActiveSeatsByEventId(eventId);
    }
}