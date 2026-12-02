package com.inghubs.ticketing.event;

import com.inghubs.ticketing.events.TicketingEvents;
import com.inghubs.ticketing.events.TicketingEvents.ReservationCreatedPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Keeps the read-side seat counter ({@link EventSeatProjection}) in sync with reservation-service.
 * Idempotent: each {@code reservationId:status} is applied at most once. Unparseable messages
 * (poison pills) and messages with an unexpected status are logged and skipped; any other failure
 * is rethrown so the Kafka error handler retries it.
 */
@Component
public class ReservationEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(ReservationEventConsumer.class);
    private static final String PENDING = "PENDING";
    private static final String CANCELLED = "CANCELLED";

    private final EventSeatProjectionRepository projectionRepository;
    private final ProcessedReservationMessageRepository processedRepository;
    private final ObjectMapper objectMapper;

    public ReservationEventConsumer(EventSeatProjectionRepository projectionRepository,
                                    ProcessedReservationMessageRepository processedRepository,
                                    ObjectMapper objectMapper) {
        this.projectionRepository = projectionRepository;
        this.processedRepository = processedRepository;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = TicketingEvents.TOPIC_RESERVATION_LIFECYCLE, groupId = "event-service-group")
    @Transactional
    public void onReservationEvent(String message) {
        ReservationCreatedPayload payload;
        try {
            payload = objectMapper.readValue(message, ReservationCreatedPayload.class);
        } catch (JacksonException ex) {
            log.error("Skipping unparseable reservation message: {}", message, ex);
            return;
        }
        apply(payload);
    }

    void apply(ReservationCreatedPayload payload) {
        int delta;
        switch (payload.status()) {
            case PENDING -> delta = payload.seats();
            case CANCELLED -> delta = -payload.seats();
            case null, default -> {
                log.warn("Ignoring reservation {} with unexpected status {}", payload.reservationId(), payload.status());
                return;
            }
        }

        String messageId = ProcessedReservationMessage.idFor(payload.reservationId(), payload.status());
        if (processedRepository.existsById(messageId)) {
            log.debug("Duplicate reservation message {} ignored", messageId);
            return;
        }

        EventSeatProjection projection = projectionRepository.findById(payload.eventId())
                .orElseGet(() -> new EventSeatProjection(payload.eventId(), 0));
        projection.addReservedSeats(delta);

        projectionRepository.save(projection);
        processedRepository.save(new ProcessedReservationMessage(messageId));
    }
}
