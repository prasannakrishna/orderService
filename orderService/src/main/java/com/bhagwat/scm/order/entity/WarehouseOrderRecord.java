package com.bhagwat.scm.order.entity;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
/**
 * What orderService knows about one warehouse (WMS) order of a community order: the customer, the packed lines (from {@code wms.order.packed}) and whether the rider
 * delivered it (from {@code delivery.order.delivered}). The two events can arrive in either order; the delivery is applied to the customer lines once, when both are known,
 * and {@code appliedAt} marks it done (the idempotence of the whole flow). {@code linesJson}: [{lineRef, sku, productId, variantId, quantity}].
 */
@Entity
@Table(name = "warehouse_order_records")
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class WarehouseOrderRecord {
    @Id
    @Column(name = "wms_order_id", length = 100)
    private String wmsOrderId;
    @Column(name = "community_order_id", nullable = false)
    private Long communityOrderId;
    @Column(name = "customer_id", nullable = false)
    private String customerId;
    @Column(name = "lines_json", columnDefinition = "text")
    private String linesJson;
    @Column(name = "packed_at")
    private Instant packedAt;
    @Column(name = "delivered_at")
    private Instant deliveredAt;
    @Column(name = "applied_at")
    private Instant appliedAt;
}
