package com.inghubs.ticketing.event;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

/** The caller's {@link Pageable} defines the order of every list query. */
public interface EventRepository extends JpaRepository<Event, UUID> {

    Page<Event> findByOwnerId(UUID ownerId, Pageable pageable);

    /** Events a non-admin may see: every published event plus the caller's own drafts. */
    @Query("""
            SELECT e FROM Event e
            WHERE e.published = true OR e.ownerId = :callerId
            """)
    Page<Event> findVisibleTo(@Param("callerId") UUID callerId, Pageable pageable);

    /** Same visibility rule as {@link #findVisibleTo}, restricted to one owner. */
    @Query("""
            SELECT e FROM Event e
            WHERE e.ownerId = :ownerId
              AND (e.published = true OR e.ownerId = :callerId)
            """)
    Page<Event> findVisibleToByOwner(@Param("callerId") UUID callerId,
                                     @Param("ownerId") UUID ownerId,
                                     Pageable pageable);

    @Query("""
            SELECT e FROM Event e
            WHERE e.published = true
              AND (CAST(:query AS string) IS NULL
                   OR LOWER(e.title) LIKE LOWER(CONCAT('%', CAST(:query AS string), '%'))
                   OR LOWER(e.venue) LIKE LOWER(CONCAT('%', CAST(:query AS string), '%')))
              AND (CAST(:from AS instant) IS NULL OR e.startsAt >= :from)
              AND (CAST(:to AS instant) IS NULL OR e.endsAt <= :to)
            """)
    Page<Event> searchPublishedEvents(@Param("query") String query,
                                      @Param("from") Instant from,
                                      @Param("to") Instant to,
                                      Pageable pageable);
}
