package com.inghubs.ticketing.event;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EventRepository extends JpaRepository<Event, UUID> {

    @Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)
    @Query("SELECT e FROM Event e WHERE e.id = :id")
    Optional<Event> findByIdWithOptimisticLock(@Param("id") UUID id);

    List<Event> findByOwnerId(UUID ownerId);

    @Query("""
            SELECT e FROM Event e
            WHERE e.published = true
              AND (CAST(:query AS string) IS NULL
                   OR LOWER(e.title) LIKE LOWER(CONCAT('%', CAST(:query AS string), '%'))
                   OR LOWER(e.venue) LIKE LOWER(CONCAT('%', CAST(:query AS string), '%')))
              AND (CAST(:from AS instant) IS NULL OR e.startsAt >= :from)
              AND (CAST(:to AS instant) IS NULL OR e.endsAt <= :to)
            ORDER BY e.startsAt ASC
            """)
    List<Event> searchPublishedEvents(@Param("query") String query,
                                      @Param("from") Instant from,
                                      @Param("to") Instant to);
}