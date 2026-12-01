package com.inghubs.ticketing.event;

import com.inghubs.ticketing.security.UserPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Ownership check used from {@code @PreAuthorize} expressions as {@code @eventSecurity}. */
@Component("eventSecurity")
public class EventSecurity {

    private final EventRepository eventRepository;

    public EventSecurity(EventRepository eventRepository) {
        this.eventRepository = eventRepository;
    }

    /** Returns true for unknown events, so the service answers 404 instead of a misleading 403. */
    public boolean isOwner(UUID eventId, Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            return false;
        }
        return eventRepository.findById(eventId)
                .map(event -> event.isOwnedBy(principal.id()))
                .orElse(true);
    }
}
