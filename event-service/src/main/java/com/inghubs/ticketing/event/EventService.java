package com.inghubs.ticketing.event;

import com.inghubs.ticketing.audit.AuditAction;
import com.inghubs.ticketing.audit.AuditResourceType;
import com.inghubs.ticketing.audit.AuditService;
import com.inghubs.ticketing.common.BusinessConflictException;
import com.inghubs.ticketing.common.ResourceNotFoundException;
import com.inghubs.ticketing.event.dto.EventDtos.EventRequest;
import com.inghubs.ticketing.event.dto.EventDtos.EventResponse;
import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.events.TicketingEvents.EventSyncedPayload;
import com.inghubs.ticketing.outbox.OutboxWriter;
import com.inghubs.ticketing.security.UserPrincipal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Event lifecycle. Authorization (role and ownership) is enforced in the controller with
 * {@code @PreAuthorize}; this class enforces business rules and publishes every change to
 * reservation-service through the outbox.
 */
@Service
public class EventService {

    static final int MAX_PAGE_SIZE = 100;

    /** The id breaks ties, so events with the same start time keep one order across pages. */
    private static final Sort LIST_ORDER = Sort.by("startsAt", "id");

    private final EventRepository eventRepository;
    private final EventSeatProjectionRepository seatProjectionRepository;
    private final OutboxWriter outboxWriter;
    private final AuditService auditService;

    public EventService(EventRepository eventRepository,
                        EventSeatProjectionRepository seatProjectionRepository,
                        OutboxWriter outboxWriter,
                        AuditService auditService) {
        this.eventRepository = eventRepository;
        this.seatProjectionRepository = seatProjectionRepository;
        this.outboxWriter = outboxWriter;
        this.auditService = auditService;
    }

    @Transactional
    public EventResponse createEvent(EventRequest request, UserPrincipal principal) {
        validateDates(request.startsAt(), request.endsAt());
        Event event = eventRepository.save(new Event(
                principal.id(),
                request.title(),
                request.venue(),
                request.startsAt(),
                request.endsAt(),
                request.capacity()
        ));
        enqueueOutbox(event);
        auditService.record(principal.id(), AuditAction.EVENT_CREATED, AuditResourceType.EVENT, event.getId());
        return EventResponse.from(event, 0);
    }

    @Transactional
    public EventResponse updateEvent(UUID eventId, EventRequest request, UserPrincipal principal) {
        validateDates(request.startsAt(), request.endsAt());
        Event event = findEvent(eventId);

        int reservedSeats = reservedSeats(eventId);
        if (request.capacity() < reservedSeats) {
            throw new BusinessConflictException("Capacity (" + request.capacity()
                    + ") cannot be less than already reserved seats (" + reservedSeats + ").");
        }

        event.updateDetails(request.title(), request.venue(), request.startsAt(), request.endsAt(), request.capacity());
        Event saved = eventRepository.saveAndFlush(event);
        enqueueOutbox(saved);
        auditService.record(principal.id(), AuditAction.EVENT_UPDATED, AuditResourceType.EVENT, eventId);
        return EventResponse.from(saved, reservedSeats);
    }

    @Transactional
    public EventResponse publishEvent(UUID eventId, UserPrincipal principal) {
        Event event = findEvent(eventId);
        event.publish();
        Event saved = eventRepository.saveAndFlush(event);
        enqueueOutbox(saved);
        auditService.record(principal.id(), AuditAction.EVENT_PUBLISHED, AuditResourceType.EVENT, eventId);
        return EventResponse.from(saved, reservedSeats(eventId));
    }

    /**
     * Admins see every event. Everyone else sees published events plus their own drafts,
     * so drafts are never exposed to other users.
     */
    @Transactional(readOnly = true)
    public Page<EventResponse> listEvents(UUID ownerId, int page, int size, UserPrincipal principal) {
        Pageable pageable = pageRequest(page, size);
        Page<Event> events;
        if (principal.isAdmin()) {
            events = ownerId != null
                    ? eventRepository.findByOwnerId(ownerId, pageable)
                    : eventRepository.findAll(pageable);
        } else {
            events = ownerId != null
                    ? eventRepository.findVisibleToByOwner(principal.id(), ownerId, pageable)
                    : eventRepository.findVisibleTo(principal.id(), pageable);
        }
        return toResponses(events);
    }

    @Transactional(readOnly = true)
    public Page<EventResponse> searchPublicEvents(Instant from, Instant to, String query, int page, int size) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("'to' must not be before 'from'.");
        }
        String normalizedQuery = (query == null || query.isBlank()) ? null : query.trim();
        return toResponses(eventRepository.searchPublishedEvents(normalizedQuery, from, to, pageRequest(page, size)));
    }

    private Event findEvent(UUID eventId) {
        return eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
    }

    private static Pageable pageRequest(int page, int size) {
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("'size' must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        // JPA takes the row offset as an int.
        if (page < 0 || (long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("'page' is out of range.");
        }
        return PageRequest.of(page, size, LIST_ORDER);
    }

    /** Loads seat counts for the whole page in one query instead of one query per event. */
    private Page<EventResponse> toResponses(Page<Event> events) {
        Map<UUID, Integer> reservedByEvent = seatProjectionRepository
                .findAllById(events.stream().map(Event::getId).toList())
                .stream()
                .collect(Collectors.toMap(EventSeatProjection::getEventId, EventSeatProjection::getReservedSeats));
        return events.map(e -> EventResponse.from(e, reservedByEvent.getOrDefault(e.getId(), 0)));
    }

    private int reservedSeats(UUID eventId) {
        return seatProjectionRepository.findById(eventId)
                .map(EventSeatProjection::getReservedSeats)
                .orElse(0);
    }

    private void enqueueOutbox(Event event) {
        outboxWriter.enqueue(TicketingEvents.TOPIC_EVENT_LIFECYCLE, event.getId(), new EventSyncedPayload(
                event.getId(),
                event.getOwnerId(),
                event.getTitle(),
                event.getVenue(),
                event.getStartsAt(),
                event.getEndsAt(),
                event.getCapacity(),
                event.isPublished(),
                Instant.now()
        ));
    }

    private static void validateDates(Instant startsAt, Instant endsAt) {
        if (!endsAt.isAfter(startsAt)) {
            throw new IllegalArgumentException("Event end time must be after start time.");
        }
    }
}
