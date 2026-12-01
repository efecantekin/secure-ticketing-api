package com.inghubs.ticketing.outbox;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Serializes a payload and stores it in the outbox. Must run inside the transaction of the
 * business change, so the change and its event are committed (or rolled back) together.
 */
@Component
public class OutboxWriter {

    private final OutboxEventRepository repository;
    private final ObjectMapper objectMapper;

    public OutboxWriter(OutboxEventRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String topic, Object messageKey, Object payload) {
        repository.save(new OutboxEvent(topic, messageKey.toString(), objectMapper.writeValueAsString(payload)));
    }
}
