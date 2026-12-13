package com.bhagwat.scm.order.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The relay is where an order event leaves the service: it gives a flat payload the event standard's eventId and occurredAt, from the outbox row. */
class OrderOutboxRelayStampTest {
    private static final ObjectMapper M = new ObjectMapper();

    @SuppressWarnings("unchecked")
    private String relayOne(String payload) throws Exception {
        OrderOutboxRepository repo = mock(OrderOutboxRepository.class);
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        OrderOutboxEvent e = new OrderOutboxEvent();
        e.setId(77L);
        e.setTopic("community-orders");
        e.setMessageKey("k");
        e.setPayload(payload);
        e.setCreatedAt(LocalDateTime.of(2026, 12, 12, 14, 30, 0));
        when(repo.findTop100ByStatusOrderByCreatedAtAsc("PENDING")).thenReturn(List.of(e));
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        new OrderOutboxRelay(repo, kafka).relay();
        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("community-orders"), eq("k"), sent.capture());
        return sent.getValue();
    }

    @Test void aFlatEventLeavesWithTheRowIdAsEventIdAndTheRowTimeAsWhenItHappened() throws Exception {
        var n = M.readTree(relayOne("{\"communityId\":\"c1\",\"orderIds\":[1,2]}"));
        assertEquals("order-77", n.get("eventId").asText());
        assertEquals(LocalDateTime.of(2026, 12, 12, 14, 30, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toString(), n.get("occurredAt").asText());
        assertEquals("c1", n.get("communityId").asText());
        assertFalse(n.has("eventType"));                  // never invented
    }

    @Test void anEventThatAlreadyHasAnIdIsSentAsItIs() throws Exception {
        String json = "{\"eventId\":\"mine\",\"occurredAt\":\"2020-01-01T00:00:00Z\"}";
        assertEquals(json, relayOne(json));
    }
}
