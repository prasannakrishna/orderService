package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.event.CustomerOrderCreatedEvent;
import com.bhagwat.scm.order.repository.CustomerOrderHeaderRepository;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Real customer-order-events messages (src/test/resources/kafka/customer-order-events-real.jsonl, read from the topic on 2026-12-10). */
class CustomerOrderEventConsumerTest {

    static List<String> real() throws IOException {
        try (var in = CustomerOrderEventConsumerTest.class.getResourceAsStream("/kafka/customer-order-events-real.jsonl")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().filter(l -> !l.isBlank()).toList();
        }
    }

    @Test
    void realFlatMessageParses() throws IOException {
        List<String> real = real();
        assertEquals(3, real.size());
        CustomerOrderCreatedEvent e = CustomerOrderEventConsumer.parse(real.get(0));
        assertEquals("cddb97d0-6d82-4cf5-955f-7a8625b1b538", e.getOrderId());
        assertEquals("retail-132758", e.getCustomerId());
        assertEquals(1, e.getQuantity());
        assertEquals(0, new BigDecimal("75.00").compareTo(e.getPricePerUnit()));
        assertEquals("63c9ad5d-9593-4da0-85f5-952b0e8b4d66", e.getSellerId());
        assertEquals(Instant.parse("2026-11-29T07:57:58.395884Z"), e.getCreatedAt());
        real.forEach(CustomerOrderEventConsumer::parse);
    }

    @Test
    void envelopeAroundTheSameEventParses() throws IOException {
        String flat = real().get(0);
        String enveloped = "{\"eventId\":\"ev-1\",\"eventType\":\"CUSTOMER_ORDER_CREATED\",\"source\":\"cartManager\",\"timestamp\":\"2026-11-29T07:57:58Z\",\"payload\":" + flat + "}";
        assertEquals("cddb97d0-6d82-4cf5-955f-7a8625b1b538", CustomerOrderEventConsumer.parse(enveloped).getOrderId());
    }

    @Test
    void poisonMessagesAreIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> CustomerOrderEventConsumer.parse("not json"));
        assertThrows(IllegalArgumentException.class, () -> CustomerOrderEventConsumer.parse("{\"eventType\":\"CUSTOMER_ORDER_CREATED\"}"));
        assertThrows(IllegalArgumentException.class, () -> CustomerOrderEventConsumer.parse(""));
    }

    @Test
    void duplicateOrderIsASkip() throws IOException {
        CustomerOrderHeaderRepository repo = mock(CustomerOrderHeaderRepository.class);
        when(repo.existsById("cddb97d0-6d82-4cf5-955f-7a8625b1b538")).thenReturn(true);
        var consumer = new CustomerOrderEventConsumer(repo, null, null);
        assertDoesNotThrow(() -> consumer.onCustomerOrderMessage(real().get(0)));
        verify(repo, never()).save(any());
    }
}
