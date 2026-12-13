package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.common.OrderType;
import com.bhagwat.scm.order.entity.SellerReplenishmentOrder;
import com.bhagwat.scm.order.entity.SellerReplenishmentOrderLine;
import com.bhagwat.scm.order.repository.SellerReplenishmentOrderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Consumes requests asking a seller to fulfil demand, from either a warehouse
 * (wmsService) or a store (storeService). Either origin can additionally flag
 * the request as "please produce this" (productionRequest=true), which is
 * recorded as OrderType.OrderToSeller instead of OrderToStock/OrderToStore.
 * All variants funnel into the same persisted record and the same
 * manager-approval gate before the seller is notified — see
 * SellerReplenishmentOrderService.approve().
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SellerReplenishmentOrderConsumer {

    private final SellerReplenishmentOrderRepository repository;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "order-to-stock.requested",
            groupId = "orderService-seller-replenishment",
            containerFactory = "stringKafkaListenerContainerFactory")
    @Transactional
    public void onOrderToStockRequested(String message) {
        handle(message, OrderType.OrderToStock, "WAREHOUSE", "requestId", "requesterFacilityId");
    }

    @KafkaListener(topics = "order-to-store.requested",
            groupId = "orderService-seller-replenishment",
            containerFactory = "stringKafkaListenerContainerFactory")
    @Transactional
    public void onOrderToStoreRequested(String message) {
        handle(message, OrderType.OrderToStore, "STORE", "requestId", "storeId");
    }

    @SuppressWarnings("unchecked")
    private void handle(String message, OrderType defaultOrderType, String requesterType,
                         String idKey, String requesterIdKey) {
        try {
            Map<String, Object> payload = objectMapper.readValue(message, Map.class);

            // Either origin can flag a request as "please produce this" instead of
            // "please ship existing stock" — same approval gate, different terminal
            // event (see SellerReplenishmentOrderService.approve()).
            boolean isProductionRequest = Boolean.TRUE.equals(payload.get("productionRequest"))
                    || "true".equalsIgnoreCase(str(payload.get("productionRequest")));
            OrderType orderType = isProductionRequest ? OrderType.OrderToSeller : defaultOrderType;

            String requestId = str(payload.get(idKey));
            String sellerId = str(payload.get("sellerId"));
            String requesterId = str(payload.get(requesterIdKey));
            if (requestId == null || sellerId == null || requesterId == null) {
                log.warn("Dropping {} event with missing required fields: {}", orderType, payload);
                return;
            }

            if (repository.existsById(requestId)) {
                log.info("Seller replenishment request {} already recorded, skipping", requestId);
                return;
            }

            SellerReplenishmentOrder order = SellerReplenishmentOrder.builder()
                    .requestId(requestId)
                    .orderType(orderType)
                    .sellerId(sellerId)
                    .requesterType(requesterType)
                    .requesterId(requesterId)
                    .requesterPincode(blankToNull(str(payload.get("requesterPincode"))))
                    .requiredByDate(date(payload.get("requiredByDate")))
                    .build();

            Object linesObj = payload.get("lines");
            if (linesObj instanceof List<?> rawLines) {
                for (Object o : rawLines) {
                    if (o instanceof Map<?, ?> lineMap) {
                        Map<String, Object> line = (Map<String, Object>) lineMap;
                        order.getLines().add(SellerReplenishmentOrderLine.builder()
                                .order(order)
                                .skuId(str(line.get("skuId")))
                                .productName(str(line.get("productName")))
                                .quantity(toBigDecimal(line.get("quantity")))
                                .build());
                    }
                }
            }

            repository.save(order);
            log.info("Recorded {} request {} from {}={} for sellerId={}, awaiting manager approval",
                    orderType, requestId, requesterType, requesterId, sellerId);

        } catch (Exception e) {
            log.error("Failed to process {} event: {} — payload={}", defaultOrderType, e.getMessage(), message, e);
        }
    }

    private String str(Object o) { return o != null ? o.toString() : null; }
    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private static java.time.LocalDate date(Object o) {
        if (o == null || o.toString().length() < 10) return null;
        try { return java.time.LocalDate.parse(o.toString().substring(0, 10)); } catch (Exception e) { return null; }
    }

    private BigDecimal toBigDecimal(Object o) {
        if (o == null) return BigDecimal.ZERO;
        if (o instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        try { return new BigDecimal(o.toString()); } catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }
}
