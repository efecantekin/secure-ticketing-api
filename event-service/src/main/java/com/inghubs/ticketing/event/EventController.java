package com.inghubs.ticketing.event;

import com.inghubs.ticketing.security.UserPrincipal;
import com.inghubs.ticketing.event.dto.EventDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/events")
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZER', 'ADMIN')")
    public EventResponse createEvent(@Valid @RequestBody EventRequest request,
                                     @AuthenticationPrincipal UserPrincipal principal) {
        return eventService.createEvent(principal.id(), request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN') or @eventSecurity.isOwner(#id, authentication)")
    public EventResponse updateEvent(@PathVariable UUID id,
                                     @Valid @RequestBody EventRequest request) {
        return eventService.updateEvent(id, request);
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize("hasRole('ADMIN') or @eventSecurity.isOwner(#id, authentication)")
    public EventResponse publishEvent(@PathVariable UUID id) {
        return eventService.publishEvent(id);
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<EventResponse> listEvents(@RequestParam(required = false) UUID ownerId) {
        return eventService.listEvents(ownerId);
    }

    @GetMapping("/public")
    public List<EventResponse> getPublicEvents(@RequestParam(required = false) Instant from,
                                               @RequestParam(required = false) Instant to,
                                               @RequestParam(required = false) String q) {
        return eventService.searchPublicEvents(from, to, q);
    }
}