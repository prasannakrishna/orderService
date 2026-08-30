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

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "request_id", nullable = false)
    private SellerReplenishmentOrder order;

    @Column(name = "sku_id", nullable = false, length = 100)
    private String skuId;

    @Column(name = "product_name", length = 255)
    private String productName;

    @Column(name = "quantity", precision = 12, scale = 3)
    private BigDecimal quantity;
}
