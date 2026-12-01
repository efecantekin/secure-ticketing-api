package com.inghubs.ticketing.reservation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.events.TicketingEvents.EventSyncedPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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
        try {
            EventSyncedPayload payload = objectMapper.readValue(message, EventSyncedPayload.class);
            EventProjection projection = projectionRepository.findById(payload.eventId())
                    .map(existing -> {
                        existing.syncFromEvent(payload.title(), payload.capacity(), payload.published(), payload.startsAt(), payload.endsAt());
                        return existing;
                    })
                    .orElseGet(() -> new EventProjection(
                            payload.eventId(),
                            payload.title(),
                            payload.capacity(),
                            payload.published(),
                            payload.startsAt(),
                            payload.endsAt()
                    ));
            projectionRepository.save(projection);
        } catch (Exception ex) {
            log.error("Failed to consume event lifecycle message: {}", message, ex);
        }
    }
}