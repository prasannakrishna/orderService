package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.common.OrderType;
import com.bhagwat.scm.order.entity.SellerReplenishmentOrder;
import com.bhagwat.scm.order.repository.SellerReplenishmentOrderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class SellerReplenishmentOrderService {

    /** Same physical topic sellerService's ShippingOrderConsumer already listens on for every other seller-facing order. */
    private static final String SHIPPING_ORDERS_TOPIC = "seller.shipping-orders";

    /** Production requests don't create a ShippingOrder (no existing stock to ship) — they create a draft ProductionPlan instead. */
    private static final String PRODUCTION_REQUESTS_TOPIC = "seller.production-requests";

    private final SellerReplenishmentOrderRepository repository;
    private final KafkaTemplate<String, String> stringKafkaTemplate;
    private final ObjectMapper objectMapper;

    public List<SellerReplenishmentOrder> listPending() {
        return repository.findByStatus("CREATED");
    }

    @Transactional
    public SellerReplenishmentOrder approve(String requestId, String approvedBy) {
        SellerReplenishmentOrder order = repository.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Seller replenishment request not found: " + requestId));
        if (!"CREATED".equals(order.getStatus())) {
            throw new IllegalStateException("Request " + requestId + " is not pending approval (status=" + order.getStatus() + ")");
        }

        order.setStatus("APPROVED");
        order.setApprovedAt(LocalDateTime.now());
        order.setApprovedBy(approvedBy);
        repository.save(order);

        if (order.getOrderType() == OrderType.OrderToSeller) {
            publishProductionRequest(order);
        } else {
            publishShippingOrder(order);
        }

        return order;
    }

    /**
     * OrderToStock/OrderToStore: seller ships from existing stock.
     * ShippingOrderConsumer.mapOrderType() already understands ORDER_TO_SITE
     * (warehouse) and ORDER_TO_STORE (store) — reusing sellerService's
     * existing, proven order-notification pipeline rather than building a
     * parallel one.
     */
    private void publishShippingOrder(SellerReplenishmentOrder order) {
        String sellerFacingType = order.getOrderType() == OrderType.OrderToStock ? "ORDER_TO_SITE" : "ORDER_TO_STORE";

        Map<String, Object> payload = Map.of(
                "orderId", order.getRequestId(),
                "orderType", sellerFacingType,
                "sellerId", order.getSellerId(),
                "destinationId", order.getRequesterId(),
                "destinationName", order.getRequesterId(),
                "status", "PENDING",
                "items", order.getLines().stream()
                        .map(l -> Map.of("skuId", (Object) l.getSkuId(), "qty", (Object) l.getQuantity()))
                        .collect(Collectors.toList())
        );

        try {
            String json = objectMapper.writeValueAsString(payload);
            stringKafkaTemplate.send(SHIPPING_ORDERS_TOPIC, json);
            log.info("Approved {} request {} — published to seller.shipping-orders for sellerId={}",
                    order.getOrderType(), order.getRequestId(), order.getSellerId());
        } catch (Exception e) {
            log.error("Failed to publish approved seller replenishment order {}: {}", order.getRequestId(), e.getMessage(), e);
            throw new RuntimeException("Failed to notify seller for request " + order.getRequestId(), e);
        }
    }

    /** OrderToSeller: no existing stock to ship — asks the seller to produce it instead. */
    private void publishProductionRequest(SellerReplenishmentOrder order) {
        Map<String, Object> payload = Map.of(
                "requestId", order.getRequestId(),
                "sellerId", order.getSellerId(),
                "requesterType", order.getRequesterType(),
                "requesterId", order.getRequesterId(),
                "lines", order.getLines().stream()
                        .map(l -> Map.of(
                                "skuId", (Object) l.getSkuId(),
                                "productName", (Object) (l.getProductName() != null ? l.getProductName() : ""),
                                "quantity", (Object) l.getQuantity()))
                        .collect(Collectors.toList())
        );

        try {
            String json = objectMapper.writeValueAsString(payload);
            stringKafkaTemplate.send(PRODUCTION_REQUESTS_TOPIC, json);
            log.info("Approved OrderToSeller request {} — published to seller.production-requests for sellerId={}",
                    order.getRequestId(), order.getSellerId());
        } catch (Exception e) {
            log.error("Failed to publish approved production request {}: {}", order.getRequestId(), e.getMessage(), e);
            throw new RuntimeException("Failed to notify seller for production request " + order.getRequestId(), e);
        }
    }

    @Transactional
    public SellerReplenishmentOrder reject(String requestId, String rejectedBy) {
        SellerReplenishmentOrder order = repository.findById(requestId)
                .orElseThrow(() -> new IllegalArgumentException("Seller replenishment request not found: " + requestId));
        order.setStatus("REJECTED");
        order.setApprovedAt(LocalDateTime.now());
        order.setApprovedBy(rejectedBy);
        return repository.save(order);
    }
}
