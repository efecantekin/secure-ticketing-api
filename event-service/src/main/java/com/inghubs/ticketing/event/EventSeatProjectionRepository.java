package com.inghubs.ticketing.event;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface EventSeatProjectionRepository extends JpaRepository<EventSeatProjection, UUID> {}