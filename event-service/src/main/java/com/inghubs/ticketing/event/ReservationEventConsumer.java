package com.inghubs.ticketing.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.events.TicketingEvents.ReservationCreatedPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class ReservationEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(ReservationEventConsumer.class);
    private final EventSeatProjectionRepository projectionRepository;
    private final ObjectMapper objectMapper;

    public ReservationEventConsumer(EventSeatProjectionRepository projectionRepository, ObjectMapper objectMapper) {
        this.projectionRepository = projectionRepository;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TicketingEvents.TOPIC_RESERVATION_LIFECYCLE, groupId = "event-service-group")
    @Transactional
    public void onReservationEvent(String message) {
        try {
            ReservationCreatedPayload payload = objectMapper.readValue(message, ReservationCreatedPayload.class);
            EventSeatProjection projection = projectionRepository.findById(payload.eventId())
                    .orElseGet(() -> new EventSeatProjection(payload.eventId(), 0));
            int delta = "CANCELLED".equalsIgnoreCase(payload.status()) ? -payload.seats() : payload.seats();
            projection.addReservedSeats(delta);
            projectionRepository.save(projection);
        } catch (Exception ex) {
            log.error("Failed to consume reservation event: {}", message, ex);
        }
    }
}