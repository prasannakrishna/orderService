package com.bhagwat.scm.order.kafka;
// Copy of com.bhagwat.scm.kafka.reader.TolerantEventReader (shared-library/api-kafka): orderService does not depend on api-kafka. Keep the two in step.

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;

/**
 * Reads the raw JSON text of a Kafka record whether the producer sent a {@code KafkaEventEnvelope}
 * ({@code {eventId,eventType,source,timestamp,payload:{...}}}) or the business object itself (flat).
 * No Spring needed. This class is meant to be copied verbatim into a service that does not depend on api-kafka
 * (only Jackson is required); orderService has such a copy.
 *
 * <p>A record that is blank, not JSON or not a JSON object is a poison message: {@link #read} throws
 * {@link IllegalArgumentException}, which a listener container should treat as not retryable (straight to the DLT).
 */
public final class TolerantEventReader {

    private static final ObjectMapper DEFAULT = new ObjectMapper().findAndRegisterModules();

    private TolerantEventReader() { }

    /**
     * @param payload   the business payload: the envelope's {@code payload}, or the whole object when flat
     * @param eventId   the envelope's eventId, else the flat object's {@code eventId}; null when it has none
     * @param eventType the envelope's eventType, else the flat object's {@code eventType}; null when it has none
     * @param timestamp the envelope's timestamp (ISO-8601 text or epoch seconds); null when flat or unparsable
     * @param envelope  true when the record carried an envelope
     */
    public record Event(JsonNode payload, String eventId, String eventType, Instant timestamp, boolean envelope) {
        public <T> T payloadAs(ObjectMapper mapper, Class<T> type) {
            try {
                return mapper.treeToValue(payload, type);
            } catch (Exception e) {
                throw new IllegalArgumentException("payload is not a " + type.getSimpleName() + ": " + e.getMessage(), e);
            }
        }
    }

    public static Event read(String raw) {
        return read(DEFAULT, raw);
    }

    public static Event read(ObjectMapper mapper, String raw) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("empty Kafka message");
        JsonNode root;
        try {
            root = mapper.readTree(raw);
        } catch (Exception e) {
            throw new IllegalArgumentException("Kafka message is not JSON: " + e.getMessage(), e);
        }
        if (root == null || !root.isObject()) throw new IllegalArgumentException("Kafka message is not a JSON object");
        boolean envelope = root.hasNonNull("eventId") && root.hasNonNull("eventType") && root.get("payload") != null && root.get("payload").isObject();
        JsonNode payload = envelope ? root.get("payload") : root;
        return new Event(payload, text(root, "eventId"), text(root, "eventType"), envelope ? instant(root.get("timestamp")) : null, envelope);
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }

    private static Instant instant(JsonNode v) {
        if (v == null || v.isNull()) return null;
        try {
            if (v.isNumber()) return Instant.ofEpochMilli(v.asLong() > 100_000_000_000L ? v.asLong() : v.asLong() * 1000);
            return Instant.parse(v.asText());
        } catch (Exception e) {
            return null;
        }
    }
}
