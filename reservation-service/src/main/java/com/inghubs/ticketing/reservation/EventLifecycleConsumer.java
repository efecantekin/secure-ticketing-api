package com.inghubs.ticketing.reservation;

import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.events.TicketingEvents.EventSyncedPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Maintains the local {@link EventProjection} that reservations are validated against.
 * Messages carry the full event state (upsert), so redelivery is naturally idempotent;
 * messages are keyed by event id, so they arrive in order per event.
 */
@Component
public class EventLifecycleConsumer {

    private static final Logger log = LoggerFactory.getLogger(EventLifecycleConsumer.class);

    private final EventProjectionRepository projectionRepository;
    private final ObjectMapper objectMapper;

    public EventLifecycleConsumer(EventProjectionRepository projectionRepository, ObjectMapper objectMapper) {
        this.projectionRepository = projectionRepository;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TicketingEvents.TOPIC_EVENT_LIFECYCLE, groupId = "reservation-service-group")
    @Transactional
    public void onEventLifecycle(String message) {
        EventSyncedPayload payload;
        try {
            payload = objectMapper.readValue(message, EventSyncedPayload.class);
        } catch (JacksonException ex) {
            log.error("Skipping unparseable event lifecycle message: {}", message, ex);
            return;
        }
        apply(payload);
    }

    void apply(EventSyncedPayload payload) {
        EventProjection projection = projectionRepository.findById(payload.eventId())
                .map(existing -> {
                    existing.syncFromEvent(payload.title(), payload.capacity(), payload.published(),
                            payload.startsAt(), payload.endsAt());
                    return existing;
                })
                .orElseGet(() -> new EventProjection(payload.eventId(), payload.title(), payload.capacity(),
                        payload.published(), payload.startsAt(), payload.endsAt()));
        projectionRepository.save(projection);
    }
}
