package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.common.OrderType;
import com.bhagwat.scm.order.entity.SellerReplenishmentOrder;
import com.bhagwat.scm.order.repository.SellerReplenishmentOrderRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** A warehouse's request for stock, from the event wmsService sends to the shipping order the seller receives. */
class SellerReplenishmentFlowTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private SellerReplenishmentOrderRepository repo;
    private KafkaTemplate<String, String> kafka;
    private SellerReplenishmentOrder saved;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repo = mock(SellerReplenishmentOrderRepository.class);
        kafka = mock(KafkaTemplate.class);
        when(repo.save(any())).thenAnswer(i -> { saved = i.getArgument(0); return saved; });
    }

    private static final String EVENT = "{\"requestId\":\"SR-1\",\"requesterFacilityId\":\"F-WH\",\"requesterPincode\":\"561203\",\"sellerId\":\"S1\",\"productionRequest\":false,"
            + "\"requiredByDate\":\"2026-12-23\",\"lines\":[{\"skuId\":\"K1\",\"productName\":\"Ghee 1kg\",\"quantity\":35},{\"skuId\":\"K2\",\"productName\":\"\",\"quantity\":36}]}";

    @Test
    void theRequestIsRecordedWithThePinAndTheDate() {
        new SellerReplenishmentOrderConsumer(repo, json).onOrderToStockRequested(EVENT);
        assertEquals(OrderType.OrderToStock, saved.getOrderType());
        assertEquals("WAREHOUSE", saved.getRequesterType());
        assertEquals("F-WH", saved.getRequesterId());
        assertEquals("561203", saved.getRequesterPincode());
        assertEquals(LocalDate.of(2026, 12, 23), saved.getRequiredByDate());
        assertEquals(2, saved.getLines().size());
        assertEquals(36, saved.getLines().get(1).getQuantity().intValue());
    }

    @Test
    void aBlankPinOrNoDateIsKeptAsNothing() {
        new SellerReplenishmentOrderConsumer(repo, json).onOrderToStockRequested(EVENT.replace("\"561203\"", "\"\"").replace("\"requiredByDate\":\"2026-12-23\",", ""));
        assertNull(saved.getRequesterPincode());
        assertNull(saved.getRequiredByDate());
    }

    @Test
    void approvalPublishesAnOrderToSiteWithTheWarehousesPinItsDateAndItsLines() throws Exception {
        new SellerReplenishmentOrderConsumer(repo, json).onOrderToStockRequested(EVENT);
        when(repo.findById("SR-1")).thenReturn(Optional.of(saved));
        new SellerReplenishmentOrderService(repo, kafka, json).approve("SR-1", "manager");
        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("seller.shipping-orders"), sent.capture());
        JsonNode e = json.readTree(sent.getValue());
        assertEquals("ORDER_TO_SITE", e.get("orderType").asText());
        assertEquals("SR-1", e.get("orderId").asText());
        assertEquals("S1", e.get("sellerId").asText());
        assertEquals("F-WH", e.get("destinationId").asText());
        assertEquals("561203", e.get("deliveryPincode").asText());
        assertEquals("2026-12-23", e.get("deliverByDate").asText());
        assertEquals("PENDING", e.get("status").asText());
        assertEquals(2, e.get("items").size());
        assertEquals("K1", e.get("items").get(0).get("skuId").asText());
        assertEquals(35, e.get("items").get(0).get("qty").asInt());
        assertEquals("Ghee 1kg", e.get("items").get(0).get("productName").asText());
        assertFalse(e.get("items").get(1).has("productName"), "a name that was not given is not made up");
    }

    @Test
    void withoutAPinOrDateNeitherIsPublishedAndNothingFails() throws Exception {
        new SellerReplenishmentOrderConsumer(repo, json).onOrderToStockRequested(EVENT.replace("\"561203\"", "\"\"").replace("\"requiredByDate\":\"2026-12-23\",", ""));
        when(repo.findById("SR-1")).thenReturn(Optional.of(saved));
        new SellerReplenishmentOrderService(repo, kafka, json).approve("SR-1", "manager");
        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("seller.shipping-orders"), sent.capture());
        JsonNode e = json.readTree(sent.getValue());
        assertFalse(e.has("deliveryPincode"));
        assertFalse(e.has("deliverByDate"));
    }

    @Test
    void theApprovedOrderAnswersAsFiniteJsonItsLinesDoNotPointBack() throws Exception {
        new SellerReplenishmentOrderConsumer(repo, json).onOrderToStockRequested(EVENT);
        JsonNode j = json.readTree(json.writeValueAsString(saved));
        assertEquals(2, j.get("lines").size());
        assertFalse(j.get("lines").get(0).has("order"));
        assertNotNull(saved.toString());
    }
}
