package com.inghubs.ticketing.event;

import com.inghubs.ticketing.event.dto.EventDtos.EventRequest;
import com.inghubs.ticketing.event.dto.EventDtos.EventResponse;
import com.inghubs.ticketing.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/events")
@Tag(name = "Events", description = "Event management and public discovery")
public class EventController {

    private static final String OWNER_OR_ADMIN =
            "hasRole('ADMIN') or (hasRole('ORGANIZER') and @eventSecurity.isOwner(#id, authentication))";

    private static final String DEFAULT_PAGE_SIZE = "20";
    private static final String PAGING = "Ordered by start time. Page numbers start at 0; size is 1-100 (default 20).";

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ORGANIZER', 'ADMIN')")
    @Operation(summary = "Create a draft event owned by the caller")
    public EventResponse createEvent(@Valid @RequestBody EventRequest request,
                                     @AuthenticationPrincipal UserPrincipal principal) {
        return eventService.createEvent(request, principal);
    }

    @PutMapping("/{id}")
    @PreAuthorize(OWNER_OR_ADMIN)
    @Operation(summary = "Update an event (owner or admin)")
    public EventResponse updateEvent(@PathVariable UUID id,
                                     @Valid @RequestBody EventRequest request,
                                     @AuthenticationPrincipal UserPrincipal principal) {
        return eventService.updateEvent(id, request, principal);
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize(OWNER_OR_ADMIN)
    @Operation(summary = "Publish a draft event (owner or admin)")
    public EventResponse publishEvent(@PathVariable UUID id,
                                      @AuthenticationPrincipal UserPrincipal principal) {
        return eventService.publishEvent(id, principal);
    }

    @GetMapping
    @Operation(summary = "List events visible to the caller, optionally filtered by owner", description = PAGING)
    public PagedModel<EventResponse> listEvents(@RequestParam(required = false) UUID ownerId,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size,
                                                @AuthenticationPrincipal UserPrincipal principal) {
        return new PagedModel<>(eventService.listEvents(ownerId, page, size, principal));
    }

    @GetMapping("/public")
    @SecurityRequirements
    @Operation(summary = "Search published events (no authentication required)", description = PAGING)
    public PagedModel<EventResponse> getPublicEvents(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        return new PagedModel<>(eventService.searchPublicEvents(from, to, q, page, size));
    }
}
