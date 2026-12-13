package com.bhagwat.scm.order.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;

@Entity
@Table(name = "seller_replenishment_order_lines")
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class SellerReplenishmentOrderLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The owning side: left out of JSON, equals/hashCode and toString so that an order and its lines do not point at each other forever. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "request_id", nullable = false)
    @com.fasterxml.jackson.annotation.JsonIgnore
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private SellerReplenishmentOrder order;

    @Column(name = "sku_id", nullable = false, length = 100)
    private String skuId;

    @Column(name = "product_name", length = 255)
    private String productName;

    @Column(name = "quantity", precision = 12, scale = 3)
    private BigDecimal quantity;
}
