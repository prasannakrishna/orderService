package com.bhagwat.scm.order.event;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Kafka event published by cartService when a community cart is closed/allocated.
 * Consumed from topic: community-order-events
 *
 * Supports TWO formats:
 *   1. Full format (from CommunityCartAllocateRequest via outbox): has productLines with customerLines
 *   2. Legacy format (from CommunityOrderCreatedEvent DTO): has flat items list
 *
 * The consumer checks productLines first, falls back to items.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class CommunityOrderCreatedEvent {
    private String eventType;
    private String communityOrderId;
    private String communityId;
    private String calendarUnit;

    // ── Community metadata (from CommunityCartAllocateRequest) ────────────
    private String communityType;      // PRIVATE / PUBLIC
    private String category;
    private String city;
    private Integer currentMembersCount;
    private String orderStatus;        // RELEASED (from cartService)
    private String orderType;          // CommunityOrder

    // ── Dates ─────────────────────────────────────────────────────────────
    @JsonAlias("cartCheckoutDate")
    private String checkoutDate;       // cartCheckoutDate as string
    private String shipByDate;         // ship-by date as string
    private String deliveryDate;       // expected delivery as string

    // ── Financials ────────────────────────────────────────────────────────
    @JsonAlias("orderValue")
    private BigDecimal totalAmount;    // orderValue
    @JsonAlias("orderCurrency")
    private String currency;           // orderCurrency
    private String subscriptionCartType; // CalendarUnit name (alternative to calendarUnit)

    // ── Full format: product lines with nested customer lines ─────────────
    private List<ProductLineDto> productLines;

    // ── Legacy format: flat item list (no customer breakdown) ─────────────
    private List<CommunityOrderItemDto> items;

    private Instant createdAt;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductLineDto {
        private String sellerId;
        private String productId;
        private String variantId;
        private Integer orderQuantity;
        private List<CustomerLineDto> customerLines;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CustomerLineDto {
        private String customerId;
        private String addressId;
        private String productId;
        private String variantId;
        private Integer orderQuantity;
        private String clusterId;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CommunityOrderItemDto {
        private String productId;
        private String variantId;
        private String sellerId;
        private Integer quantity;
        private BigDecimal price;
    }
}
