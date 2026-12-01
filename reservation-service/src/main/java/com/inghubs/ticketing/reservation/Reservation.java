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

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * A seat reservation. State machine:
 * <pre>
 *   PENDING ──confirm (before expiresAt)──▶ CONFIRMED
 *      │                                        │
 *      ├──cancel─────────────────────────────────┴──▶ CANCELLED (final)
 *      └──hold expired (sweeper)──────────────────────▶ CANCELLED
 * </pre>
 * A PENDING reservation holds its seats only until {@code expiresAt}; after that its seats no
 * longer count against capacity, even before the sweeper has formally cancelled it.
 * {@code @Version} prevents a concurrent confirm, cancel or expiry from silently overwriting each other.
 */
@Entity
@Table(name = "reservations", indexes = {
    @Index(name = "idx_reservations_event_status", columnList = "event_id, status"),
    @Index(name = "idx_reservations_user", columnList = "user_id"),
    @Index(name = "idx_reservations_status_expires", columnList = "status, expires_at")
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

    /** End of the hold for a PENDING reservation. Irrelevant once CONFIRMED or CANCELLED. */
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Version
    private Long version;

    protected Reservation() {}

    public Reservation(UUID eventId, UUID userId, int seats, Instant now, Duration holdDuration) {
        this.eventId = eventId;
        this.userId = userId;
        this.seats = seats;
        this.status = ReservationStatus.PENDING;
        this.createdAt = now;
        this.expiresAt = now.plus(holdDuration);
    }

    /** True for a PENDING reservation whose hold has run out; such seats are free again. */
    public boolean isHoldExpired(Instant now) {
        return status == ReservationStatus.PENDING && !now.isBefore(expiresAt);
    }

    /**
     * Confirms a pending reservation. Confirming twice is a no-op.
     *
     * @return true if the status changed
     */
    public boolean confirm(Instant now) {
        if (status == ReservationStatus.CANCELLED) {
            throw new BusinessConflictException("A cancelled reservation cannot be confirmed.");
        }
        if (status == ReservationStatus.CONFIRMED) {
            return false;
        }
        if (isHoldExpired(now)) {
            throw new BusinessConflictException("The reservation hold has expired. Please reserve again.");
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

    /**
     * Ends an expired hold. Does nothing if the reservation was confirmed or cancelled meanwhile.
     *
     * @return true if the hold was expired by this call
     */
    public boolean expireHold(Instant now) {
        if (!isHoldExpired(now)) {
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
    public Instant getExpiresAt() { return expiresAt; }
    public Long getVersion() { return version; }
}
