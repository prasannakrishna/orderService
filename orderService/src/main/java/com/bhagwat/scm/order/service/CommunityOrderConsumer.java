package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.common.OrderType;
import com.bhagwat.scm.order.constant.CalendarUnit;
import com.bhagwat.scm.order.entity.CommunityOrderCustomerLine;
import com.bhagwat.scm.order.entity.CommunityOrderHeader;
import com.bhagwat.scm.order.entity.CommunityOrderHeaderDocument;
import com.bhagwat.scm.order.entity.CommunityOrderProductLine;
import com.bhagwat.scm.order.event.CommunityOrderCreatedEvent;
import com.bhagwat.scm.order.repository.CommunityOrderHeaderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class CommunityOrderConsumer {

    private final MongoTemplate mongoTemplate;
    private final CommunityOrderHeaderRepository communityOrderHeaderRepository;
    private final CommunityOrderProducer communityOrderProducer;

    /**
     * Consumes CommunityOrderCreatedEvent from cartService checkout.
     * Writes to both PostgreSQL (CommunityOrderHeader) and MongoDB (CommunityOrderHeaderDocument).
     *
     * IMPORTANT: Maps ALL fields from cartService including:
     *   - Community metadata (type, category, city, membersCount)
     *   - Delivery dates (shipByDate, deliveryDate)
     *   - Product lines WITH customer lines (per-customer allocation breakdown)
     */
    @KafkaListener(topics = "community-order-events", groupId = "order-service",
            containerFactory = "kafkaListenerContainerFactory")
    @Transactional
    public void consumeCommunityOrder(@Payload CommunityOrderCreatedEvent event) {
        log.info("Received community-order-events for communityId={} checkoutDate={}",
                event.getCommunityId(), event.getCheckoutDate());

        CalendarUnit calendarUnit = parseCalendarUnit(
                event.getCalendarUnit() != null ? event.getCalendarUnit() : event.getSubscriptionCartType());
        LocalDate checkoutDate = event.getCheckoutDate() != null
                ? LocalDate.parse(event.getCheckoutDate())
                : LocalDate.now();
        // Idempotency: outbox relay is at-least-once. A redelivered checkout must not
        // create a second order (and a second allocation + shipping orders).
        var existing = communityOrderHeaderRepository
                .findFirstByCommunityIdAndSubscriptionCartTypeAndCartCheckoutDate(
                        event.getCommunityId(), calendarUnit, checkoutDate);
        if (existing.isPresent()) {
            log.info("Duplicate community-order-events ignored: community={} freq={} checkout={} → order {}",
                    event.getCommunityId(), calendarUnit, checkoutDate, existing.get().getId());
            return;
        }

        // Build CommunityOrderHeader — map ALL fields from cartService
        CommunityOrderHeader header = CommunityOrderHeader.builder()
                .communityId(event.getCommunityId())
                .communityType(parseCommunityType(event.getCommunityType()))
                .category(event.getCategory())
                .orderStatus(parseOrderStatus(event.getOrderStatus()))
                .orderType(OrderType.CommunityOrder)
                .subscriptionCartType(calendarUnit)
                .cartCheckoutDate(checkoutDate)
                .shipByDate(event.getShipByDate() != null ? LocalDate.parse(event.getShipByDate()) : null)
                .deliveryDate(event.getDeliveryDate() != null ? LocalDate.parse(event.getDeliveryDate()) : null)
                .orderValue(event.getTotalAmount() != null ? event.getTotalAmount().doubleValue() : 0.0)
                .orderCurrency(event.getCurrency() != null ? event.getCurrency() : "INR")
                .membersCount(event.getCurrentMembersCount() != null ? event.getCurrentMembersCount() : 0)
                .city(event.getCity())
                .build();

        // Map product lines WITH customer lines (full per-customer breakdown)
        if (event.getProductLines() != null) {
            event.getProductLines().forEach(p -> {
                CommunityOrderProductLine productLine = CommunityOrderProductLine.builder()
                        .header(header)
                        .sellerId(p.getSellerId() != null ? p.getSellerId() : "unknown")
                        .productId(p.getProductId() != null ? p.getProductId() : "unknown")
                        .variantId(p.getVariantId() != null ? p.getVariantId() : "default")
                        .totalOrderQuantity(p.getOrderQuantity() != null ? p.getOrderQuantity() : 0)
                        .orderQuantity(p.getOrderQuantity() != null ? p.getOrderQuantity() : 0)
                        .creationDate(LocalDateTime.now())
                        .lastUpdatedDate(LocalDateTime.now())
                        .build();

                // Map customer lines — this is the per-customer demand breakdown
                if (p.getCustomerLines() != null) {
                    p.getCustomerLines().forEach(c -> {
                        CommunityOrderCustomerLine customerLine = CommunityOrderCustomerLine.builder()
                                .header(header)
                                .productLine(productLine)
                                .customerId(c.getCustomerId())
                                .addressId(c.getAddressId() != null ? c.getAddressId() : "")
                                .productId(c.getProductId() != null ? c.getProductId() : p.getProductId())
                                .variantId(c.getVariantId() != null ? c.getVariantId() : p.getVariantId())
                                .clusterId(c.getClusterId() != null ? c.getClusterId() : "")
                                .orderQuantity(c.getOrderQuantity() != null ? c.getOrderQuantity() : 0)
                                .creationDate(LocalDateTime.now())
                                .lastUpdatedDate(LocalDateTime.now())
                                .build();
                        productLine.getCustomerLines().add(customerLine);
                    });
                }

                header.getProductLines().add(productLine);
            });
        } else if (event.getItems() != null) {
            // Fallback: old event format with flat items (no customer lines)
            event.getItems().forEach(item -> {
                CommunityOrderProductLine productLine = CommunityOrderProductLine.builder()
                        .header(header)
                        .sellerId(item.getSellerId() != null ? item.getSellerId() : "unknown")
                        .productId(item.getProductId() != null ? item.getProductId() : "unknown")
                        .variantId(item.getVariantId() != null ? item.getVariantId() : "default")
                        .totalOrderQuantity(item.getQuantity() != null ? item.getQuantity() : 0)
                        .orderQuantity(item.getQuantity() != null ? item.getQuantity() : 0)
                        .creationDate(LocalDateTime.now())
                        .lastUpdatedDate(LocalDateTime.now())
                        .build();
                header.getProductLines().add(productLine);
            });
        }

        CommunityOrderHeader saved = communityOrderHeaderRepository.save(header);
        log.info("Saved CommunityOrderHeader to PostgreSQL: id={} community={} products={} status={}",
                saved.getId(), event.getCommunityId(),
                saved.getProductLines().size(), saved.getOrderStatus());

        // Build MongoDB document (read model for allocationService)
        List<CommunityOrderHeaderDocument.ProductDemand> productDemands = saved.getProductLines().stream()
                .map(pl -> CommunityOrderHeaderDocument.ProductDemand.builder()
                        .productId(pl.getProductId())
                        .variantId(pl.getVariantId())
                        .totalQuantity(pl.getTotalOrderQuantity() != null ? pl.getTotalOrderQuantity() : 0)
                        .build())
                .collect(Collectors.toList());

        CommunityOrderHeaderDocument doc = CommunityOrderHeaderDocument.builder()
                .id(event.getCommunityOrderId() != null ? event.getCommunityOrderId() : String.valueOf(saved.getId()))
                .communityId(event.getCommunityId())
                .productDemand(productDemands)
                .build();

        mongoTemplate.save(doc, "community_orders");
        log.info("Saved CommunityOrderHeaderDocument to MongoDB for communityId={}", event.getCommunityId());

        // If order status is RELEASED, publish to "community-orders" for allocationService
        // RELEASED at checkout → hand to allocationService (the only allocator).
        // Shipping orders are created later from allocation.completed (AllocationCompletedConsumer).
        if (saved.getOrderStatus() == OrderStatus.RELEASED) {
            communityOrderProducer.publishCommunityOrder(saved);
            log.info("Community order {} RELEASED — published to community-orders for allocation", saved.getId());
        }
    }

    private CommunityOrderHeader.CommunityType parseCommunityType(String type) {
        if (type == null) return CommunityOrderHeader.CommunityType.PUBLIC;
        try { return CommunityOrderHeader.CommunityType.valueOf(type.toUpperCase()); }
        catch (Exception e) { return CommunityOrderHeader.CommunityType.PUBLIC; }
    }

    private OrderStatus parseOrderStatus(String status) {
        if (status == null) return OrderStatus.CREATED;
        try { return OrderStatus.valueOf(status.toUpperCase()); }
        catch (Exception e) { return OrderStatus.CREATED; }
    }

    private CalendarUnit parseCalendarUnit(String value) {
        if (value == null) return CalendarUnit.DAY;
        try {
            return CalendarUnit.valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            return CalendarUnit.DAY;
        }
    }
}
