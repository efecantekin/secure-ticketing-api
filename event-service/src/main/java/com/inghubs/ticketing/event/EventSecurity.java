package com.inghubs.ticketing.event;

import com.inghubs.ticketing.security.UserPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component("eventSecurity")
public class EventSecurity {

    private final EventRepository eventRepository;

    public EventSecurity(EventRepository eventRepository) {
        this.eventRepository = eventRepository;
    }

    public boolean isOwner(UUID eventId, Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            return false;
        }
        return eventRepository.findById(eventId)
                .map(event -> event.getOwnerId().equals(principal.id()))
                .orElse(false);
    }
}