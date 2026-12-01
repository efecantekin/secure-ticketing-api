package com.inghubs.ticketing.reservation;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "event_projections")
public class EventProjection {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private int capacity;

    @Column(nullable = false)
    private boolean published;

    private Instant startsAt;
    private Instant endsAt;

    @Version
    private Long version;

    protected EventProjection() {}

    public EventProjection(UUID id, String title, int capacity, boolean published, Instant startsAt, Instant endsAt) {
        this.id = id;
        this.title = title;
        this.capacity = capacity;
        this.published = published;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
    }

    public void syncFromEvent(String title, int capacity, boolean published, Instant startsAt, Instant endsAt) {
        this.title = title;
        this.capacity = capacity;
        this.published = published;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
    }

    /** Seats can be booked until the event ends. */
    public boolean hasEnded(Instant now) {
        return endsAt != null && !now.isBefore(endsAt);
    }

    public UUID getId() { return id; }
    public String getTitle() { return title; }
    public int getCapacity() { return capacity; }
    public boolean isPublished() { return published; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
}