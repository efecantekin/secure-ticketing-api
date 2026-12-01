package com.inghubs.ticketing.reservation;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "reservations", indexes = {
    @Index(name = "idx_reservations_event_status", columnList = "event_id, status"),
    @Index(name = "idx_reservations_user", columnList = "user_id")
})
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReservationStatus status;

    @Column(nullable = false)
    private int seats;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Reservation() {}

    public Reservation(UUID eventId, UUID userId, int seats) {
        this.eventId = eventId;
        this.userId = userId;
        this.seats = seats;
        this.status = ReservationStatus.PENDING;
        this.createdAt = Instant.now();
    }

    public void confirm() {
        if (this.status == ReservationStatus.CANCELLED) {
            throw new IllegalStateException("Cancelled reservation cannot be confirmed.");
        }
        this.status = ReservationStatus.CONFIRMED;
    }

    public void cancel() {
        if (this.status == ReservationStatus.CANCELLED) {
            return; // Idempotent cancel
        }
        this.status = ReservationStatus.CANCELLED;
    }

    public UUID getId() { return id; }
    public UUID getEventId() { return eventId; }
    public UUID getUserId() { return userId; }
    public ReservationStatus getStatus() { return status; }
    public int getSeats() { return seats; }
    public Instant getCreatedAt() { return createdAt; }
}