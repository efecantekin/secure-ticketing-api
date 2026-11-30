package com.inghubs.ticketing.event;

import com.inghubs.ticketing.common.BusinessConflictException;
import com.inghubs.ticketing.common.ResourceNotFoundException;
import com.inghubs.ticketing.event.dto.EventDtos.EventRequest;
import com.inghubs.ticketing.event.dto.EventDtos.EventResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class EventService {

    private final EventRepository eventRepository;
    private final EventSeatAvailabilityPort seatAvailabilityPort;

    public EventService(EventRepository eventRepository, EventSeatAvailabilityPort seatAvailabilityPort) {
        this.eventRepository = eventRepository;
        this.seatAvailabilityPort = seatAvailabilityPort;
    }

    @Transactional
    public EventResponse createEvent(UUID ownerId, EventRequest request) {
        validateDates(request.startsAt(), request.endsAt());
        Event event = new Event(
                ownerId,
                request.title(),
                request.venue(),
                request.startsAt(),
                request.endsAt(),
                request.capacity()
        );
        Event saved = eventRepository.save(event);
        return toResponse(saved, 0);
    }

    @Transactional
    public EventResponse updateEvent(UUID eventId, EventRequest request) {
        validateDates(request.startsAt(), request.endsAt());
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));

        int reservedSeats = seatAvailabilityPort.countReservedSeats(eventId);
        if (request.capacity() < reservedSeats) {
            throw new BusinessConflictException(
                    "Capacity (" + request.capacity() + ") cannot be less than already reserved seats (" + reservedSeats + ")."
            );
        }

        event.updateDetails(
                request.title(),
                request.venue(),
                request.startsAt(),
                request.endsAt(),
                request.capacity()
        );
        return toResponse(eventRepository.save(event), reservedSeats);
    }

    @Transactional
    public EventResponse publishEvent(UUID eventId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
        event.publish();
        int reservedSeats = seatAvailabilityPort.countReservedSeats(eventId);
        return toResponse(eventRepository.save(event), reservedSeats);
    }

    @Transactional(readOnly = true)
    public List<EventResponse> listEvents(UUID ownerId) {
        List<Event> events = (ownerId != null)
                ? eventRepository.findByOwnerId(ownerId)
                : eventRepository.findAll();

        return events.stream()
                .map(e -> toResponse(e, seatAvailabilityPort.countReservedSeats(e.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<EventResponse> searchPublicEvents(Instant from, Instant to, String query) {
        String normalizedQuery = (query == null || query.isBlank()) ? null : query.trim();
        return eventRepository.searchPublishedEvents(normalizedQuery, from, to).stream()
                .map(e -> toResponse(e, seatAvailabilityPort.countReservedSeats(e.getId())))
                .toList();
    }

    private void validateDates(Instant startsAt, Instant endsAt) {
        if (!endsAt.isAfter(startsAt)) {
            throw new IllegalArgumentException("Event end time must be after start time.");
        }
    }

private EventResponse toResponse(Event event, int reservedSeats) {
        return EventResponse.from(event, reservedSeats);
    }
}