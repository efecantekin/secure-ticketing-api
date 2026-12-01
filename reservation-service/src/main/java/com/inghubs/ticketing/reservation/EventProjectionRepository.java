package com.inghubs.ticketing.reservation;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface EventProjectionRepository extends JpaRepository<EventProjection, UUID> {

    @Lock(LockModeType.OPTIMISTIC_FORCE_INCREMENT)
    @Query("SELECT e FROM EventProjection e WHERE e.id = :id")
    Optional<EventProjection> findByIdWithOptimisticLock(@Param("id") UUID id);
}