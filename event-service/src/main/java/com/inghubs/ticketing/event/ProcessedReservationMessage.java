package com.inghubs.ticketing.event;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Deduplication record for reservation lifecycle messages. Kafka delivers at least once,
 * so a redelivered message must not move the seat counter twice. A reservation contributes
 * at most one message per status, so {@code reservationId:status} identifies a message.
 */
@Entity
@Table(name = "processed_reservation_messages")
public class ProcessedReservationMessage {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected ProcessedReservationMessage() {}

    public ProcessedReservationMessage(String id) {
        this.id = id;
        this.processedAt = Instant.now();
    }

    public static String idFor(UUID reservationId, String status) {
        return reservationId + ":" + status;
    }

    public String getId() { return id; }
    public Instant getProcessedAt() { return processedAt; }
}
