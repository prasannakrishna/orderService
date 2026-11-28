package com.bhagwat.scm.order.controller;

import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.entity.CustomerOrderHeader;
import com.bhagwat.scm.order.repository.CustomerOrderHeaderRepository;
import com.bhagwat.scm.order.service.OrderDeliveredProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderDeliveredEventTest {

    private CustomerOrderHeaderRepository repo;
    private KafkaTemplate<String, Object> kafka;
    private CustomerOrderController controller;
    private CustomerOrderHeader order;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        repo = mock(CustomerOrderHeaderRepository.class);
        kafka = mock(KafkaTemplate.class);
        controller = new CustomerOrderController(repo, mock(MongoTemplate.class), new OrderDeliveredProducer(kafka));
        order = CustomerOrderHeader.builder()
                .orderId("ord-1").customerId("cust-1").communityId("comm-1")
                .productId("prod-1").variantId("var-1").sellerId("sell-1").quantity(2)
                .orderStatus(OrderStatus.OUT_FOR_DELIVERY).build();
        when(repo.findById("ord-1")).thenReturn(Optional.of(order));
        when(repo.save(any(CustomerOrderHeader.class))).thenAnswer(i -> i.getArgument(0));
    }

    @SuppressWarnings("unchecked")
    @Test
    void firstMoveToDelivered_publishesProofWithCustomerCommunityProductAndSeller() {
        ResponseEntity<CustomerOrderHeader> res = controller.updateStatus("ord-1", "delivered");
        assertEquals(200, res.getStatusCode().value());

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(kafka).send(eq("order.delivered"), eq("ord-1"), payload.capture());
        Map<String, Object> event = (Map<String, Object>) payload.getValue();
        assertEquals("ord-1", event.get("orderId"));
        assertEquals("cust-1", event.get("customerId"));
        assertEquals("comm-1", event.get("communityId"));
        assertTrue(event.get("deliveredAt") instanceof String);
        List<Map<String, Object>> items = (List<Map<String, Object>>) event.get("items");
        assertEquals(1, items.size());
        assertEquals("prod-1", items.get(0).get("productId"));
        assertEquals("sell-1", items.get(0).get("sellerId"));
        assertEquals("var-1", items.get(0).get("variantId"));
    }

    @Test
    void settingDeliveredAgain_doesNotPublishASecondProof() {
        controller.updateStatus("ord-1", "DELIVERED");
        controller.updateStatus("ord-1", "DELIVERED");
        verify(kafka, times(1)).send(eq("order.delivered"), eq("ord-1"), any());
    }

    @Test
    void otherStatuses_doNotPublish() {
        controller.updateStatus("ord-1", "SHIPPED");
        controller.updateStatus("ord-1", "CANCELLED");
        verify(kafka, never()).send(eq("order.delivered"), any(), any());
    }

    @Test
    void failedPublish_doesNotUndoTheStatusChange() {
        doThrow(new RuntimeException("broker down")).when(kafka).send(eq("order.delivered"), any(), any());
        ResponseEntity<CustomerOrderHeader> res = controller.updateStatus("ord-1", "DELIVERED");
        assertEquals(200, res.getStatusCode().value());
        assertEquals(OrderStatus.DELIVERED, order.getOrderStatus());
        verify(repo).save(order);
    }

    @Test
    void unknownStatus_is400_unknownOrder_is404_andNothingIsPublished() {
        assertEquals(400, controller.updateStatus("ord-1", "TELEPORTED").getStatusCode().value());
        assertEquals(404, controller.updateStatus("missing", "DELIVERED").getStatusCode().value());
        verify(kafka, never()).send(eq("order.delivered"), any(), any());
    }
}
