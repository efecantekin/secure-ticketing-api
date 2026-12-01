package com.inghubs.ticketing.event;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "event_seat_projections")
public class EventSeatProjection {

    @Id
    private UUID eventId;
    private int reservedSeats;

    protected EventSeatProjection() {}

    public EventSeatProjection(UUID eventId, int reservedSeats) {
        this.eventId = eventId;
        this.reservedSeats = reservedSeats;
    }

    public UUID getEventId() { return eventId; }
    public int getReservedSeats() { return reservedSeats; }
    public void addReservedSeats(int delta) { this.reservedSeats = Math.max(0, this.reservedSeats + delta); }
}