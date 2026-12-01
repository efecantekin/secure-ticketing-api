package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.common.BusinessConflictException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * A seat reservation. State machine:
 * <pre>
 *   PENDING ──confirm──▶ CONFIRMED
 *      │                     │
 *      └──────cancel─────────┴──▶ CANCELLED (final)
 * </pre>
 * {@code @Version} prevents a concurrent confirm and cancel from silently overwriting each other.
 */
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

    @Version
    private Long version;

    protected Reservation() {}

    public Reservation(UUID eventId, UUID userId, int seats) {
        this.eventId = eventId;
        this.userId = userId;
        this.seats = seats;
        this.status = ReservationStatus.PENDING;
        this.createdAt = Instant.now();
    }

    /**
     * Confirms a pending reservation. Confirming twice is a no-op.
     *
     * @return true if the status changed
     */
    public boolean confirm() {
        if (status == ReservationStatus.CANCELLED) {
            throw new BusinessConflictException("A cancelled reservation cannot be confirmed.");
        }
        if (status == ReservationStatus.CONFIRMED) {
            return false;
        }
        status = ReservationStatus.CONFIRMED;
        return true;
    }

    /**
     * Cancels the reservation and releases its seats. Cancelling twice is a no-op, so the
     * seats are released only once.
     *
     * @return true if the status changed
     */
    public boolean cancel() {
        if (status == ReservationStatus.CANCELLED) {
            return false;
        }
        status = ReservationStatus.CANCELLED;
        return true;
    }

    public boolean isOwnedBy(UUID candidateUserId) {
        return userId.equals(candidateUserId);
    }

    public UUID getId() { return id; }
    public UUID getEventId() { return eventId; }
    public UUID getUserId() { return userId; }
    public ReservationStatus getStatus() { return status; }
    public int getSeats() { return seats; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getVersion() { return version; }
}
