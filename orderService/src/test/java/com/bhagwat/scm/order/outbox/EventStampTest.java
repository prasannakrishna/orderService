package com.bhagwat.scm.order.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class EventStampTest {
    private static final ObjectMapper M = new ObjectMapper();
    private static final Instant T = Instant.parse("2026-12-12T09:00:00Z");

    private static JsonNode stamp(String json) throws Exception {
        return M.readTree(EventStamp.stamp(json, "svc-42", T, "topic.name"));
    }

    @Test void aFlatPayloadGetsTheThreeStandardFieldsAndKeepsEverythingElse() throws Exception {
        JsonNode n = stamp("{\"orderId\":\"o1\",\"qty\":3,\"nested\":{\"a\":1}}");
        assertEquals("svc-42", n.get("eventId").asText());
        assertEquals("2026-12-12T09:00:00Z", n.get("occurredAt").asText());
        assertEquals("topic.name", n.get("eventType").asText());
        assertEquals("o1", n.get("orderId").asText());
        assertEquals(3, n.get("qty").asInt());
        assertEquals(1, n.get("nested").get("a").asInt());
    }

    @Test void anExistingEventIdTimeAndTypeAreNeverOverwritten() throws Exception {
        JsonNode n = stamp("{\"eventId\":\"mine\",\"occurredAt\":\"2020-01-01T00:00:00Z\",\"eventType\":\"X\",\"a\":1}");
        assertEquals("mine", n.get("eventId").asText());
        assertEquals("2020-01-01T00:00:00Z", n.get("occurredAt").asText());
        assertEquals("X", n.get("eventType").asText());
    }

    @Test void otherNamesForTheIdAndTheTimeCount() throws Exception {
        JsonNode n = stamp("{\"event_id\":\"e\",\"timestamp\":\"2026-01-01T00:00:00Z\",\"a\":1}");
        assertFalse(n.has("eventId"));
        assertFalse(n.has("occurredAt"));
        assertEquals("topic.name", n.get("eventType").asText());
    }

    @Test void anEntityIdIsNotAnEventId() throws Exception {
        JsonNode n = stamp("{\"id\":7,\"a\":1}");
        assertEquals("svc-42", n.get("eventId").asText());
        assertEquals(7, n.get("id").asInt());
    }

    @Test void aBlankOrNullIdCountsAsMissing() throws Exception {
        JsonNode n = stamp("{\"eventId\":\"  \",\"occurredAt\":null}");
        assertEquals("svc-42", n.get("eventId").asText());
        assertEquals("2026-12-12T09:00:00Z", n.get("occurredAt").asText());
    }

    @Test void whatIsNotAJsonObjectIsReturnedUnchanged() {
        for (String s : new String[]{"[1,2]", "\"text\"", "not json", "", "  ", "42"}) assertEquals(s, EventStamp.stamp(s, "i", T, "t"));
        assertNull(EventStamp.stamp(null, "i", T, "t"));
    }

    @Test void aMessageThatAlreadyMeetsTheStandardIsReturnedAsTheSameText() {
        String s = "{\"eventId\":\"e\",\"occurredAt\":\"2026-01-01T00:00:00Z\",\"eventType\":\"T\"}";
        assertSame(s, EventStamp.stamp(s, "other", T, "other"));
    }

    @Test void nothingIsAddedForAMissingArgument() throws Exception {
        JsonNode n = M.readTree(EventStamp.stamp("{\"a\":1}", null, null, null));
        assertEquals(1, n.size());
        JsonNode m = M.readTree(EventStamp.stamp("{\"a\":1}", "e", null, null));
        assertEquals("e", m.get("eventId").asText());
        assertFalse(m.has("occurredAt"));
    }

    @Test void theSameEventStampedTwiceHasTheSameId() {
        String a = EventStamp.stamp("{\"a\":1}", "svc-7", T, "t");
        String b = EventStamp.stamp("{\"a\":1}", "svc-7", T, "t");
        assertEquals(a, b);
    }
}
