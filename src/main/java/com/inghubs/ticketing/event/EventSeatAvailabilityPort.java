package com.inghubs.ticketing.event;

import java.util.UUID;

public interface EventSeatAvailabilityPort {
    int countReservedSeats(UUID eventId);
}