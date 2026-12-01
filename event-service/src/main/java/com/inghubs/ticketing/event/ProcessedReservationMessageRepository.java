package com.inghubs.ticketing.event;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedReservationMessageRepository extends JpaRepository<ProcessedReservationMessage, String> {
}
