package com.bhagwat.scm.order.entity;

import com.bhagwat.scm.order.common.OrderStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.sql.Timestamp;
import java.util.List;

/**
 * Recall order — initiated by a seller to recall products from warehouse(s) or store(s).
 * Tracks which products/variants are being recalled, from which destinations, and why.
 */
@Entity
@Table(name = "recall_order_headers")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RecallOrderHeader {

    @Id
    @Column(name = "order_id", length = 36)
    private String orderId;

    /** Seller initiating the recall */
    @Column(name = "seller_id", nullable = false)
    private String sellerId;

    @Column(name = "product_id", nullable = false)
    private String productId;

    @Column(name = "variant_id")
    private String variantId;

    @Column(name = "product_name")
    private String productName;

    /** Where goods are being recalled FROM (warehouse or store party IDs, comma-separated) */
    @Column(name = "recall_from_party_ids", columnDefinition = "TEXT")
    private String recallFromPartyIds;

    /** "WAREHOUSE" or "STORE" */
    @Column(name = "recall_from_party_type")
    private String recallFromPartyType;

    /** Destination the goods should return to (seller warehouse/site) */
    @Column(name = "return_to_location_id")
    private String returnToLocationId;

    @Column(name = "return_to_location_name")
    private String returnToLocationName;

    @Column(name = "return_to_pincode")
    private String returnToPincode;

    @Column(name = "quantity_to_recall", nullable = false)
    private int quantityToRecall;

    @Column(name = "quantity_recalled")
    @Builder.Default
    private int quantityRecalled = 0;

    @Column(name = "recall_reason", columnDefinition = "TEXT")
    private String recallReason;

    /** Batch number or lot ID being recalled */
    @Column(name = "batch_lot_id")
    private String batchLotId;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_status", nullable = false)
    @Builder.Default
    private OrderStatus orderStatus = OrderStatus.CREATED;

    @Column(name = "expected_recall_date")
    private java.time.LocalDate expectedRecallDate;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Timestamp createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Timestamp updatedAt;
}
