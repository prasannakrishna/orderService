package com.bhagwat.scm.order.service;
import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.entity.CommunityOrderCustomerLine;
import com.bhagwat.scm.order.entity.CommunityOrderHeader;
import com.bhagwat.scm.order.entity.CommunityOrderProductLine;
import com.bhagwat.scm.order.entity.WarehouseOrderRecord;
import com.bhagwat.scm.order.outbox.OrderOutbox;
import com.bhagwat.scm.order.repository.CommunityOrderHeaderRepository;
import com.bhagwat.scm.order.repository.WarehouseOrderRecordRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
/**
 * A rider's delivery of a warehouse order reaches the customer's lines of the community order.
 * <ul>
 *   <li>{@code wms.order.packed}: records the order's lines (sku, quantity packed, product and variant when the event has them).</li>
 *   <li>{@code delivery.order.delivered} (deliveryService, only for warehouse orders; carries the WMS order id, the community order id and the customer id): marks the order delivered.</li>
 *   <li>When both are known the delivery is applied ONCE ({@code appliedAt}): each line's {@code deliveredQuantity} grows by the quantity of the WMS order's line (never beyond the
 *       quantity ordered), so a customer served in part stays partly delivered. The community order becomes DELIVERED when every one of its customer lines is delivered in full.
 *       Then {@code community-order.customer-delivered} goes to the outbox: cartManager advances the customer's subscription cycles from it.</li>
 *   <li>A WMS order of a community order orderService does not know is ignored. A line that cannot be told from its siblings (no product id in the event and the customer has several
 *       lines in the order) is left alone and logged, never guessed.</li>
 * </ul>
 * Why not {@code order.delivered}: cartManager already writes that event per subscription cycle (finance releases the proceeds from it, feedService opens the review); a second one
 * from here would open a second review and could pay twice.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WarehouseDeliveryService {
    public static final String CUSTOMER_DELIVERED_TOPIC = "community-order.customer-delivered";
    private final WarehouseOrderRecordRepository records;
    private final CommunityOrderHeaderRepository headers;
    private final OrderOutbox outbox;
    private final ObjectMapper json;

    @SuppressWarnings("unchecked")
    private Map<String, Object> parse(String message, String what) {
        try {
            Map<String, Object> raw = json.readValue(message, Map.class);
            return raw.get("payload") instanceof Map<?, ?> p ? (Map<String, Object>) p : raw;
        } catch (Exception e) {
            log.error("Unparseable {} message: {}", what, e.getMessage());
            return null;
        }
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public void onPacked(String message) {
        Map<String, Object> e = parse(message, "wms.order.packed");
        if (e == null) return;
        String orderId = str(e.get("order_id")), customerId = str(e.get("customer_id"));
        Long headerId = longOf(e.get("community_order_id"));
        if (orderId == null || customerId == null || headerId == null || !headers.existsById(headerId)) return;   // not a community order of ours
        WarehouseOrderRecord r = records.findById(orderId).orElseGet(() -> WarehouseOrderRecord.builder().wmsOrderId(orderId).communityOrderId(headerId).customerId(customerId).build());
        if (r.getPackedAt() != null) return;                                                                      // a replay changes nothing
        List<Map<String, Object>> lines = new ArrayList<>();
        if (e.get("lines") instanceof List<?> ls) for (Object o : ls) if (o instanceof Map<?, ?> m) {
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("lineRef", str(m.get("order_line_id")));
            l.put("sku", str(m.get("sku")));
            l.put("productId", str(m.get("product_id")));
            l.put("variantId", str(m.get("variant_id")));
            l.put("quantity", intOf(m.get("qty_packed")));
            lines.add(l);
        }
        try { r.setLinesJson(json.writeValueAsString(lines)); } catch (Exception ex) { throw new IllegalStateException(ex); }
        r.setPackedAt(Instant.now());
        records.save(r);
        applyIfReady(r);
    }

    @Transactional
    public void onDelivered(String message) {
        Map<String, Object> e = parse(message, "delivery.order.delivered");
        if (e == null) return;
        String orderId = str(e.get("orderId")), customerId = str(e.get("customerId"));
        Long headerId = longOf(e.get("communityOrderId"));
        if (orderId == null || customerId == null || headerId == null || !headers.existsById(headerId)) {
            log.info("delivery.order.delivered {} ignored: not a delivery of a community order we know", orderId);
            return;
        }
        WarehouseOrderRecord r = records.findById(orderId).orElseGet(() -> WarehouseOrderRecord.builder().wmsOrderId(orderId).communityOrderId(headerId).customerId(customerId).build());
        if (r.getDeliveredAt() != null) return;                                                                   // a replay changes nothing
        Instant at = Instant.now();
        try { if (str(e.get("deliveredAt")) != null) at = Instant.parse(str(e.get("deliveredAt"))); } catch (Exception ignored) { /* the time of receipt stands */ }
        r.setDeliveredAt(at);
        records.save(r);
        applyIfReady(r);
    }

    /** Applies the delivery to the customer's lines once the order is both packed (lines known) and delivered. */
    private void applyIfReady(WarehouseOrderRecord r) {
        if (r.getAppliedAt() != null || r.getDeliveredAt() == null || r.getPackedAt() == null) return;
        CommunityOrderHeader header = headers.findById(r.getCommunityOrderId()).orElse(null);
        if (header == null) return;
        List<Map<String, Object>> wmsLines;
        try { wmsLines = json.readValue(r.getLinesJson() == null ? "[]" : r.getLinesJson(), new TypeReference<>() { }); } catch (Exception ex) { throw new IllegalStateException(ex); }
        List<CommunityOrderCustomerLine> mine = new ArrayList<>();
        Map<Long, String> seller = new HashMap<>();
        for (CommunityOrderProductLine pl : header.getProductLines())
            for (CommunityOrderCustomerLine cl : pl.getCustomerLines())
                if (r.getCustomerId().equals(cl.getCustomerId())) { mine.add(cl); seller.put(cl.getCustomerLineId(), pl.getSellerId()); }
        List<Map<String, Object>> delivered = new ArrayList<>();
        for (Map<String, Object> wl : wmsLines) {
            int qty = intOf(wl.get("quantity"));
            if (qty <= 0) continue;
            CommunityOrderCustomerLine target = match(mine, (String) wl.get("productId"), (String) wl.get("variantId"));
            if (target == null) { log.warn("WMS order {} line {}: no single customer line of community order {} to deliver to, left alone", r.getWmsOrderId(), wl.get("lineRef"), header.getId()); continue; }
            int ordered = target.getOrderQuantity() == null ? 0 : target.getOrderQuantity();
            int before = target.getDeliveredQuantity() == null ? 0 : target.getDeliveredQuantity();
            int after = Math.min(ordered, before + qty);
            target.setDeliveredQuantity(after);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("productId", target.getProductId());
            item.put("variantId", target.getVariantId());
            item.put("sellerId", seller.get(target.getCustomerLineId()));
            item.put("quantity", after - before);
            delivered.add(item);
        }
        boolean all = true;
        for (CommunityOrderProductLine pl : header.getProductLines())
            for (CommunityOrderCustomerLine cl : pl.getCustomerLines())
                all &= cl.getDeliveredQuantity() != null && cl.getOrderQuantity() != null && cl.getDeliveredQuantity() >= cl.getOrderQuantity();
        if (all && header.getOrderStatus() != OrderStatus.DELIVERED) header.setOrderStatus(OrderStatus.DELIVERED);
        headers.save(header);
        r.setAppliedAt(Instant.now());
        records.save(r);
        if (delivered.isEmpty()) return;
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("eventId", "customer-delivered:" + r.getWmsOrderId());
        ev.put("eventType", "COMMUNITY_ORDER_CUSTOMER_DELIVERED");
        ev.put("orderId", r.getWmsOrderId());
        ev.put("communityOrderId", header.getId());
        ev.put("communityId", header.getCommunityId());
        ev.put("subscriptionCartType", header.getSubscriptionCartType() == null ? null : header.getSubscriptionCartType().name());
        ev.put("customerId", r.getCustomerId());
        ev.put("deliveredAt", r.getDeliveredAt().toString());
        ev.put("items", delivered);
        outbox.write(CUSTOMER_DELIVERED_TOPIC, r.getWmsOrderId(), ev);
        log.info("WMS order {} delivered: {} line(s) of customer {} in community order {}{}", r.getWmsOrderId(), delivered.size(), r.getCustomerId(), header.getId(), all ? ", order DELIVERED" : "");
    }

    /** The customer line a WMS line belongs to: by product (and variant) when the event names them, otherwise the customer's only line. */
    static CommunityOrderCustomerLine match(List<CommunityOrderCustomerLine> mine, String productId, String variantId) {
        if (productId != null) {
            List<CommunityOrderCustomerLine> hit = mine.stream().filter(c -> productId.equals(c.getProductId()) && (variantId == null || variantId.equals(c.getVariantId()))).toList();
            return hit.size() == 1 ? hit.get(0) : null;
        }
        return mine.size() == 1 ? mine.get(0) : null;
    }
    private static String str(Object o) { return o == null ? null : o.toString(); }
    private static Long longOf(Object o) { try { return o == null ? null : Long.valueOf(o.toString().trim()); } catch (NumberFormatException e) { return null; } }
    private static int intOf(Object o) { if (o == null) return 0; try { return new java.math.BigDecimal(o.toString()).intValue(); } catch (NumberFormatException e) { return 0; } }
}
