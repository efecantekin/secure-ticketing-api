package com.inghubs.ticketing.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.inghubs.ticketing.common.BusinessConflictException;
import com.inghubs.ticketing.common.ResourceNotFoundException;
import com.inghubs.ticketing.event.dto.EventDtos.EventRequest;
import com.inghubs.ticketing.event.dto.EventDtos.EventResponse;
import com.inghubs.ticketing.event.outbox.OutboxEvent;
import com.inghubs.ticketing.event.outbox.OutboxEventRepository;
import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.events.TicketingEvents.EventSyncedPayload;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class EventService {

    private final EventRepository eventRepository;
    private final EventSeatProjectionRepository seatProjectionRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public EventService(
            EventRepository eventRepository,
            EventSeatProjectionRepository seatProjectionRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper
    ) {
        this.eventRepository = eventRepository;
        this.seatProjectionRepository = seatProjectionRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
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
        enqueueOutbox(saved);
        return toResponse(saved, 0);
    }

    @Transactional
    public EventResponse updateEvent(UUID eventId, EventRequest request) {
        validateDates(request.startsAt(), request.endsAt());
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));

        int reservedSeats = getReservedSeats(eventId);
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
        Event saved = eventRepository.save(event);
        enqueueOutbox(saved);
        return toResponse(saved, reservedSeats);
    }

    @Transactional
    public EventResponse publishEvent(UUID eventId) {
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
        event.publish();
        Event saved = eventRepository.save(event);
        enqueueOutbox(saved);
        return toResponse(saved, getReservedSeats(eventId));
    }

    @Transactional(readOnly = true)
    public List<EventResponse> listEvents(UUID ownerId) {
        List<Event> events = (ownerId != null)
                ? eventRepository.findByOwnerId(ownerId)
                : eventRepository.findAll();

        return events.stream()
                .map(e -> toResponse(e, getReservedSeats(e.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<EventResponse> searchPublicEvents(Instant from, Instant to, String query) {
        String normalizedQuery = (query == null || query.isBlank()) ? null : query.trim();
        return eventRepository.searchPublishedEvents(normalizedQuery, from, to).stream()
                .map(e -> toResponse(e, getReservedSeats(e.getId())))
                .toList();
    }

    private void enqueueOutbox(Event event) {
        try {
            EventSyncedPayload payload = new EventSyncedPayload(
                    event.getId(),
                    event.getOwnerId(),
                    event.getTitle(),
                    event.getVenue(),
                    event.getStartsAt(),
                    event.getEndsAt(),
                    event.getCapacity(),
                    event.isPublished(),
                    Instant.now()
            );
            String json = objectMapper.writeValueAsString(payload);
            outboxEventRepository.save(new OutboxEvent(
                    TicketingEvents.TOPIC_EVENT_LIFECYCLE,
                    event.getId().toString(),
                    json
            ));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize EventSyncedPayload", e);
        }
    }

    private int getReservedSeats(UUID eventId) {
        return seatProjectionRepository.findById(eventId)
                .map(EventSeatProjection::getReservedSeats)
                .orElse(0);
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