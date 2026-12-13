package com.bhagwat.scm.order.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional outbox for orderService events. Callers write inside their own transaction;
 * if the order change rolls back, the event is never published, and if the broker is down
 * the event waits in the table instead of being lost.
 */
@Component
@RequiredArgsConstructor
public class OrderOutbox {

    private final OrderOutboxRepository repository;
    private final ObjectMapper objectMapper;

    /** Joins the caller's transaction (or opens one). Payload is serialised to JSON here. */
    @Transactional(propagation = Propagation.REQUIRED)
    public void write(String topic, String key, Object payload) {
        String json;
        try {
            json = payload instanceof String s ? s : objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot serialise outbox payload for " + topic, e);
        }
        repository.save(OrderOutboxEvent.builder().topic(topic).messageKey(key).payload(json).build());
    }
}
