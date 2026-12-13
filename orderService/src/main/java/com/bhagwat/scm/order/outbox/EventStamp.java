package com.bhagwat.scm.order.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;

/**
 * The event standard for a message that is sent without an envelope: every event carries {@code eventId} (unique, and the same on a retry of the
 * same event), {@code eventType} and {@code occurredAt} (when it happened, ISO-8601 UTC). A flat payload that lacks them gets them added here; nothing
 * else in the payload is touched, so every consumer that reads the business fields keeps working.
 * <ul>
 *   <li>{@code eventId} is added only if the payload has none of {@code eventId}, {@code event_id}, {@code messageId}; the caller supplies it (an outbox row id is stable across retries).</li>
 *   <li>{@code occurredAt} is added only if the payload names no event time ({@code occurredAt}, {@code occurred_at}, {@code eventTime}, {@code event_time}, {@code timestamp});
 *       the caller supplies when the change happened (the outbox row's creation time), never the send time of a retry.</li>
 *   <li>{@code eventType} is added only if absent AND the caller knows the real type. Callers pass null when they do not: a topic name is not a type, and a consumer such as
 *       the workflow trigger takes an explicit {@code eventType} as the event code, so inventing one would change what it does.</li>
 *   <li>Anything that is not a JSON object (an array, text, an envelope's payload) is returned unchanged, as is a message that already meets the standard.</li>
 * </ul>
 * No Spring needed: this class is meant to be copied verbatim into a service that does not use api-kafka (only Jackson is required).
 */
public final class EventStamp {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String[] ID_FIELDS = {"eventId", "event_id", "messageId"};
    private static final String[] TIME_FIELDS = {"occurredAt", "occurred_at", "eventTime", "event_time", "timestamp"};

    private EventStamp() { }

    /** @return the JSON text with the missing standard fields added, or {@code json} itself when nothing needed adding or it is not a JSON object. */
    public static String stamp(String json, String eventId, Instant occurredAt, String eventType) {
        if (json == null || json.isBlank()) return json;
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (Exception e) {
            return json;
        }
        if (root == null || !root.isObject()) return json;
        ObjectNode o = (ObjectNode) root;
        boolean changed = false;
        if (eventId != null && !eventId.isBlank() && !hasAny(o, ID_FIELDS)) { o.put("eventId", eventId); changed = true; }
        if (occurredAt != null && !hasAny(o, TIME_FIELDS)) { o.put("occurredAt", occurredAt.toString()); changed = true; }
        if (eventType != null && !eventType.isBlank() && !hasAny(o, "eventType", "event_type")) { o.put("eventType", eventType); changed = true; }
        if (!changed) return json;
        try {
            return MAPPER.writeValueAsString(o);
        } catch (Exception e) {
            return json;
        }
    }

    private static boolean hasAny(ObjectNode o, String... fields) {
        for (String f : fields) {
            JsonNode v = o.get(f);
            if (v != null && !v.isNull() && !(v.isTextual() && v.asText().isBlank())) return true;
        }
        return false;
    }
}
