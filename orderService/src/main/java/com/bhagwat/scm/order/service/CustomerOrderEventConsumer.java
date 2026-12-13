package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.entity.CustomerOrderDocument;
import com.bhagwat.scm.order.entity.CustomerOrderHeader;
import com.bhagwat.scm.order.event.CustomerOrderCreatedEvent;
import com.bhagwat.scm.order.kafka.TolerantEventReader;
import com.bhagwat.scm.order.repository.CustomerOrderHeaderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
@Slf4j
public class CustomerOrderEventConsumer {

    private final CustomerOrderHeaderRepository customerOrderHeaderRepository;
    private final MongoTemplate mongoTemplate;
    private final com.bhagwat.scm.order.outbox.OrderOutbox outbox;

    @org.springframework.beans.factory.annotation.Value("${inventory-service.base-url:http://localhost:8083}")
    private String inventoryServiceUrl;
    private final org.springframework.web.client.RestTemplate restTemplate = new org.springframework.web.client.RestTemplate();

    /**
     * Idempotent consumer: checks if orderId already exists before saving.
     * PostgreSQL is the source of truth — MongoDB sync failure is non-fatal and
     * does not cause Kafka offset rollback (acknowledged independently).
     *
     * Gap 2 fix: MongoDB write is wrapped in a try/catch. If it fails, PostgreSQL
     * is already committed and the MongoDB document can be backfilled from PostgreSQL
     * later — preventing infinite Kafka retry loops caused by a MongoDB blip.
     */
    /**
     * The topic carries the flat event cartManager publishes (a {@code KafkaEventEnvelope} is accepted too). The listener takes the raw
     * JSON text: the typed JsonDeserializer of {@code kafkaListenerContainerFactory} delivered a LinkedHashMap for it
     * (MessageConversionException, customer-order-events.DLT). A message that is not JSON or has no orderId is an
     * IllegalArgumentException: not retried, one DLT record.
     */
    @KafkaListener(topics = "customer-order-events", groupId = "order-service",
            containerFactory = "customerOrderStringListenerFactory")
    @Transactional
    public void onCustomerOrderMessage(String message) {
        consumeCustomerOrder(parse(message));
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER = new com.fasterxml.jackson.databind.ObjectMapper()
            .findAndRegisterModules()
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    static CustomerOrderCreatedEvent parse(String message) {
        CustomerOrderCreatedEvent e = TolerantEventReader.read(MAPPER, message).payloadAs(MAPPER, CustomerOrderCreatedEvent.class);
        if (e.getOrderId() == null || e.getOrderId().isBlank() || e.getCustomerId() == null) {
            throw new IllegalArgumentException("customer order event without orderId/customerId: " + message);
        }
        return e;
    }

    public void consumeCustomerOrder(CustomerOrderCreatedEvent event) {
        log.info("Received customer-order-events for orderId={} customerId={}", event.getOrderId(), event.getCustomerId());

        // Idempotency check — Kafka may redeliver on consumer restart
        if (customerOrderHeaderRepository.existsById(event.getOrderId())) {
            log.info("Duplicate event ignored: orderId={} already persisted", event.getOrderId());
            return;
        }

        // Write to PostgreSQL (source of truth — inside @Transactional)
        CustomerOrderHeader header = CustomerOrderHeader.builder()
                .orderId(event.getOrderId())
                .customerId(event.getCustomerId())
                .productId(event.getProductId())
                .variantId(event.getVariantId())
                .sellerId(event.getSellerId())
                .communityId(event.getCommunityId())
                .inventoryKey(event.getInventoryKey())
                .quantity(event.getQuantity() != null ? event.getQuantity() : 0)
                .pricePerUnit(event.getPricePerUnit())
                .totalAmount(event.getTotalAmount())
                .shippingCost(event.getShippingCost())
                .taxAmount(event.getTaxAmount())
                .currency(event.getCurrency())
                .orderStatus(OrderStatus.CREATED)
                .eventCreatedAt(event.getCreatedAt())
                .build();

        customerOrderHeaderRepository.save(header);
        publishRetailShippingOrder(event);
        log.info("Saved CustomerOrderHeader to PostgreSQL for orderId={}", event.getOrderId());

        // Write to MongoDB (query/read model — outside PostgreSQL transaction scope).
        // MongoDB is eventually consistent with PostgreSQL. A failure here does NOT
        // roll back the PostgreSQL commit or trigger Kafka retry — the document can
        // be replayed/backfilled from PostgreSQL if needed.
        try {
            CustomerOrderDocument doc = CustomerOrderDocument.builder()
                    .orderId(event.getOrderId())
                    .customerId(event.getCustomerId())
                    .productId(event.getProductId())
                    .variantId(event.getVariantId())
                    .sellerId(event.getSellerId())
                    .communityId(event.getCommunityId())
                    .inventoryKey(event.getInventoryKey())
                    .quantity(event.getQuantity() != null ? event.getQuantity() : 0)
                    .pricePerUnit(event.getPricePerUnit())
                    .totalAmount(event.getTotalAmount())
                    .shippingCost(event.getShippingCost())
                    .taxAmount(event.getTaxAmount())
                    .currency(event.getCurrency())
                    .orderStatus(OrderStatus.CREATED.name())
                    .eventCreatedAt(event.getCreatedAt())
                    .savedAt(Instant.now())
                    .build();

            mongoTemplate.save(doc, "customer_orders");
            log.info("Saved CustomerOrderDocument to MongoDB for orderId={}", event.getOrderId());
        } catch (Exception e) {
            // Non-fatal: PostgreSQL is the source of truth. Log and continue.
            // A separate reconciliation job can sync missed docs from PostgreSQL → MongoDB.
            log.error("MongoDB sync failed for orderId={} — will need manual reconciliation. Cause: {}",
                    event.getOrderId(), e.getMessage());
        }
    }

    /**
     * Retail (first-time / trial) order: inventory was chosen at add-to-cart
     * (inventoryKey), so there is no allocation run — the seller gets the shipping
     * order directly. Same topic and intake as community shipping orders; the id is
     * derived from the order id so a redelivered event merges, never duplicates.
     */
    private void publishRetailShippingOrder(CustomerOrderCreatedEvent event) {
        if (event.getSellerId() == null || event.getSellerId().isBlank()) {
            log.warn("Customer order {} has no sellerId — no seller shipping order", event.getOrderId());
            return;
        }
        int ordered = event.getQuantity() != null ? event.getQuantity() : 0;
        if (ordered <= 0) return;

        // Take the units out of the allocatable pool first, so subscription allocation can't
        // promise the same stock. Failure (inventoryService down) → exception → order rolled
        // back and the event retried.
        java.util.Map<String, Object> reservation = reserveRetailStock(event, ordered);
        int qty = ((Number) reservation.getOrDefault("reservedQty", 0)).intValue();
        String allocStatus = String.valueOf(reservation.getOrDefault("status", "UNALLOCATED"));
        if (qty < ordered) {
            publishRetailShortage(event, ordered, qty);
        }
        if (qty <= 0) {
            log.warn("Customer order {}: no stock reserved for seller {} product {} — no shipping order, shortage raised",
                    event.getOrderId(), event.getSellerId(), event.getProductId());
            return;
        }
        Object sourceInventoryId = reservation.get("lines") instanceof java.util.List<?> l && !l.isEmpty()
                && l.get(0) instanceof java.util.Map<?, ?> first ? first.get("inventoryId") : null;
        Object sourceLocationId = reservation.get("lines") instanceof java.util.List<?> l2 && !l2.isEmpty()
                && l2.get(0) instanceof java.util.Map<?, ?> first2 ? first2.get("locationId") : null;

        java.util.Map<String, Object> item = new java.util.LinkedHashMap<>();
        item.put("allocationId", event.getOrderId());
        item.put("productId", event.getProductId());
        item.put("variantId", event.getVariantId());
        item.put("skuId", event.getVariantId() != null ? event.getVariantId() : event.getProductId());
        item.put("customerId", event.getCustomerId());
        item.put("customerOrderId", event.getOrderId());
        item.put("qty", qty);
        item.put("demandedQty", ordered);
        item.put("allocationStatus", allocStatus);
        item.put("sourceInventoryId", sourceInventoryId);
        item.put("sourceInventoryKey", event.getInventoryKey());
        item.values().removeIf(java.util.Objects::isNull);

        java.util.Map<String, Object> so = new java.util.LinkedHashMap<>();
        so.put("orderId", "CUS-" + event.getOrderId());
        so.put("orderType", "CUSTOMER_ORDER");
        so.put("sellerId", event.getSellerId());
        so.put("customerId", event.getCustomerId());
        so.put("communityId", event.getCommunityId());
        so.put("destinationId", event.getCustomerId());
        so.put("destinationName", "Customer " + event.getCustomerId());
        so.put("status", "PENDING");
        so.put("allocationStatus", allocStatus);
        so.put("sourceType", "SELLER_FACILITY");
        if (sourceLocationId != null) so.put("sourceLocationId", sourceLocationId.toString());
        so.put("releaseDate", java.time.LocalDate.now().toString());
        so.put("packMode", "PER_CUSTOMER");
        so.put("items", java.util.List.of(item));
        so.values().removeIf(java.util.Objects::isNull);
        try {
            outbox.write(ShippingOrderPlanner.SELLER_SHIPPING_ORDERS_TOPIC, event.getSellerId(), so);
            log.info("Retail shipping order CUS-{} → seller {}", event.getOrderId(), event.getSellerId());
        } catch (Exception e) {
            // Inside the order transaction: fail → Kafka retry/DLT, order not half-created
            throw new IllegalStateException("Failed to publish retail shipping order for " + event.getOrderId(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private java.util.Map<String, Object> reserveRetailStock(CustomerOrderCreatedEvent event, int qty) {
        java.util.Map<String, Object> req = new java.util.HashMap<>();
        req.put("orderId", event.getOrderId());
        req.put("sellerId", event.getSellerId());
        req.put("productId", event.getProductId());
        req.put("variantId", event.getVariantId());
        req.put("quantity", qty);
        java.util.Map<String, Object> resp = restTemplate.postForObject(
                inventoryServiceUrl + "/api/v1/inventory/allocatable/reserve", req, java.util.Map.class);
        return resp != null ? resp : java.util.Map.of("reservedQty", 0, "status", "UNALLOCATED");
    }

    /** Unfilled retail demand → seller's demand shortages (same topic as allocation shortages). */
    private void publishRetailShortage(CustomerOrderCreatedEvent event, int ordered, int reserved) {
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("orderId", event.getOrderId());
        payload.put("sellerId", event.getSellerId());
        payload.put("productId", event.getProductId());
        payload.put("variantId", event.getVariantId());
        payload.put("customerId", event.getCustomerId());
        payload.put("communityId", event.getCommunityId());
        payload.put("demandedQty", ordered);
        payload.put("allocatedQty", reserved);
        payload.put("shortQty", ordered - reserved);
        payload.put("reason", "INSUFFICIENT_STOCK");
        payload.values().removeIf(java.util.Objects::isNull);
        try {
            outbox.write("order-shortage-events", event.getSellerId(), payload);
        } catch (Exception e) {
            log.warn("Failed to publish retail shortage for order {}: {}", event.getOrderId(), e.getMessage());
        }
    }
}
