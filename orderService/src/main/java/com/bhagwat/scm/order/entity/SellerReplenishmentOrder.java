package com.bhagwat.scm.order.entity;

import com.bhagwat.scm.order.common.OrderType;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * A request asking a seller to supply/replenish stock, initiated by whoever
 * needs it — a warehouse (OrderType.OrderToStock) or a store
 * (OrderType.OrderToStore) — as opposed to the platform's existing
 * ORDER_TO_WAREHOUSE/ReplenishmentOrder flow, which runs the other way
 * (platform telling a warehouse to replenish).
 *
 * Requires manager approval (per the platform's existing replenishment
 * approval rule) before the seller is actually notified, at which point it's
 * published onto seller.shipping-orders — the same topic/consumer sellerService
 * already uses for every other seller-facing order notification.
 */
@Entity
@Table(name = "seller_replenishment_orders")
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class SellerReplenishmentOrder {

    @Id
    @Column(name = "request_id", nullable = false, updatable = false, length = 100)
    private String requestId;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_type", nullable = false, length = 30)
    private OrderType orderType; // OrderToStock or OrderToStore

    @Column(name = "seller_id", nullable = false, length = 100)
    private String sellerId;

    /** "WAREHOUSE" or "STORE" */
    @Column(name = "requester_type", nullable = false, length = 20)
    private String requesterType;

    @Column(name = "requester_id", nullable = false, length = 100)
    private String requesterId;

    @Column(name = "requester_pincode", length = 10)
    private String requesterPincode;

    /** The day the requester needs the stock by, if it said so; becomes the deliver-by date of the seller's shipping order. */
    @Column(name = "required_by_date")
    private java.time.LocalDate requiredByDate;
    /** CREATED -> APPROVED (published to seller) or REJECTED */
    @Column(name = "status", length = 30)
    @Builder.Default
    private String status = "CREATED";

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<SellerReplenishmentOrderLine> lines = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    @Column(name = "approved_by", length = 100)
    private String approvedBy;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        if (status == null) status = "CREATED";
    }
}
