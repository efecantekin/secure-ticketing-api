package com.inghubs.ticketing.event;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface EventRepository extends JpaRepository<Event, UUID> {

    List<Event> findByOwnerIdOrderByStartsAtAsc(UUID ownerId);

    List<Event> findAllByOrderByStartsAtAsc();

    /** Events a non-admin may see: every published event plus the caller's own drafts. */
    @Query("""
            SELECT e FROM Event e
            WHERE e.published = true OR e.ownerId = :callerId
            ORDER BY e.startsAt ASC
            """)
    List<Event> findVisibleTo(@Param("callerId") UUID callerId);

    /** Same visibility rule as {@link #findVisibleTo(UUID)}, restricted to one owner. */
    @Query("""
            SELECT e FROM Event e
            WHERE e.ownerId = :ownerId
              AND (e.published = true OR e.ownerId = :callerId)
            ORDER BY e.startsAt ASC
            """)
    List<Event> findVisibleToByOwner(@Param("callerId") UUID callerId, @Param("ownerId") UUID ownerId);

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
