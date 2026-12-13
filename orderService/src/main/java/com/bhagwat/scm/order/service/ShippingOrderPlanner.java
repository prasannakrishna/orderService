package com.bhagwat.scm.order.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The single creator of seller shipping orders.
 *
 * <p>Turns what allocation actually reserved for one subscription cycle into the
 * minimum set of shipping orders a seller has to execute:</p>
 * <ol>
 *   <li>Only <b>successful reservations</b> from a <b>seller facility</b> become seller
 *       work. STORE / WAREHOUSE reservations are fulfilled by storeService / wmsService.</li>
 *   <li>One shipping order per consolidation key
 *       {@code (order, seller, source location, delivery cluster, ship-by)}; lines stay
 *       per customer × product so the seller can pack per customer.</li>
 *   <li>Deterministic shipping order id, so redelivery / re-trigger / shortage
 *       re-allocation merge into the same order (sellerService merges lines by allocationId).</li>
 *   <li>Release date = ship-by − handling days (1, +1 if repacking needed), never in the past;
 *       DAY frequency releases immediately. Before release the seller sees it as upcoming.</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ShippingOrderPlanner {

    static final String SELLER_SHIPPING_ORDERS_TOPIC = "seller.shipping-orders";
    private static final Set<String> NON_SELLER_SOURCES = Set.of("STORE", "WAREHOUSE");

    private final com.bhagwat.scm.order.outbox.OrderOutbox outbox;

    /** Input for one allocated community order cycle. */
    public record CycleAllocation(
            String allocationRunId,
            String communityOrderHeaderId,
            String communityId,
            String frequency,
            LocalDate shipByDate,
            LocalDate deliveryDate,
            List<Map<String, Object>> assignments,
            /** customerId|productId|variantId → demanded qty */
            Map<String, Integer> demandedByLine) {}

    /** Plans and publishes. Returns the shipping order events sent. */
    public List<Map<String, Object>> planAndPublish(CycleAllocation cycle) {
        List<Map<String, Object>> sellerAssignments = cycle.assignments().stream()
                .filter(a -> !NON_SELLER_SOURCES.contains(upper(a.get("sourceType"))))
                .filter(a -> intVal(a.get("qty")) > 0)
                .filter(a -> str(a.get("sellerId")) != null)
                .toList();
        int skipped = cycle.assignments().size() - sellerAssignments.size();
        if (skipped > 0) {
            log.info("Order {}: {} reservation(s) sourced from store/warehouse — not seller shipping work",
                    cycle.communityOrderHeaderId(), skipped);
        }

        Map<String, List<Map<String, Object>>> byKey = sellerAssignments.stream()
                .collect(Collectors.groupingBy(this::consolidationKey, LinkedHashMap::new, Collectors.toList()));

        List<Map<String, Object>> events = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, Object>>> e : byKey.entrySet()) {
            Map<String, Object> event = buildEvent(cycle, e.getKey(), e.getValue());
            publish(event);
            events.add(event);
        }
        log.info("Order {} run {}: {} seller shipping order(s) planned from {} reservation(s)",
                cycle.communityOrderHeaderId(), cycle.allocationRunId(), events.size(), sellerAssignments.size());
        return events;
    }

    // ── Building ─────────────────────────────────────────────────────────────

    private String consolidationKey(Map<String, Object> a) {
        return String.join("|",
                nz(str(a.get("sellerId"))),
                nz(str(a.get("locationId"))),
                nz(str(a.get("clusterId"))));
    }

    private Map<String, Object> buildEvent(CycleAllocation cycle, String key, List<Map<String, Object>> assignments) {
        String[] parts = key.split("\\|", -1);
        String sellerId = parts[0];
        String sourceLocationId = blankToNull(parts[1]);
        String clusterId = blankToNull(parts[2]);

        LocalDate shipBy = cycle.shipByDate() != null ? cycle.shipByDate()
                : cycle.deliveryDate() != null ? cycle.deliveryDate().minusDays(1) : LocalDate.now();
        boolean repack = assignments.stream().anyMatch(a -> Boolean.TRUE.equals(a.get("packagingRequired")));
        LocalDate releaseDate = releaseDate(cycle.frequency(), shipBy, repack);

        List<Map<String, Object>> items = new ArrayList<>();
        boolean partial = false;
        for (Map<String, Object> a : assignments) {
            int qty = intVal(a.get("qty"));
            Integer demanded = cycle.demandedByLine().get(lineKey(a));
            int demandedQty = demanded != null ? demanded : qty;
            String lineStatus = demandedQty > qty ? "PARTIALLY_ALLOCATED" : "ALLOCATED";
            partial |= demandedQty > qty;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("allocationId", str(a.get("correlationId")));
            item.put("productId", str(a.get("productId")));
            item.put("variantId", str(a.get("variantId")));
            item.put("skuId", Optional.ofNullable(str(a.get("variantId"))).orElse(str(a.get("productId"))));
            item.put("customerId", str(a.get("customerId")));
            item.put("customerOrderId", cycle.communityOrderHeaderId());
            item.put("qty", qty);
            item.put("demandedQty", demandedQty);
            item.put("allocationStatus", lineStatus);
            item.put("deliveryAddress", str(a.get("addressId")));
            item.put("deliveryPincode", str(a.get("deliveryPincode")));
            item.put("sourceInventoryId", a.get("inventoryId"));
            item.put("packagingRequired", Boolean.TRUE.equals(a.get("packagingRequired")));
            item.values().removeIf(Objects::isNull);
            items.add(item);
        }

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("orderId", shippingOrderId(cycle.communityOrderHeaderId(), key, shipBy));
        event.put("orderType", "COMMUNITY_ORDER");
        event.put("sellerId", sellerId);
        event.put("sourceType", "SELLER_FACILITY");
        event.put("sourceLocationId", sourceLocationId);
        event.put("communityId", cycle.communityId());
        event.put("communityOrderHeaderId", cycle.communityOrderHeaderId());
        event.put("destinationId", cycle.communityId());
        event.put("destinationName", clusterId != null
                ? "Community " + cycle.communityId() + " / cluster " + clusterId
                : "Community " + cycle.communityId());
        event.put("deliveryPincode", clusterId);
        event.put("status", "PENDING");
        event.put("allocationStatus", partial ? "PARTIALLY_ALLOCATED" : "ALLOCATED");
        event.put("allocationRunId", cycle.allocationRunId());
        event.put("subscriptionFrequency", cycle.frequency());
        event.put("shipByDate", shipBy.toString());
        event.put("deliverByDate", cycle.deliveryDate() != null ? cycle.deliveryDate().toString() : null);
        event.put("releaseDate", releaseDate.toString());
        event.put("packMode", "PER_CUSTOMER");
        event.put("items", items);
        event.values().removeIf(Objects::isNull);
        return event;
    }

    static LocalDate releaseDate(String frequency, LocalDate shipBy, boolean repack) {
        LocalDate today = LocalDate.now();
        if ("DAY".equalsIgnoreCase(frequency) || "DAILY".equalsIgnoreCase(frequency)) return today;
        int handlingDays = 1 + (repack ? 1 : 0);
        LocalDate release = shipBy.minusDays(handlingDays);
        return release.isBefore(today) ? today : release;
    }

    static String shippingOrderId(String headerId, String consolidationKey, LocalDate shipBy) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] d = sha1.digest((consolidationKey + "|" + shipBy).getBytes(StandardCharsets.UTF_8));
            return "SO-" + headerId + "-" + HexFormat.of().formatHex(d).substring(0, 10).toUpperCase();
        } catch (Exception e) {
            return "SO-" + headerId + "-" + Integer.toHexString((consolidationKey + shipBy).hashCode()).toUpperCase();
        }
    }

    static String lineKey(Map<String, Object> m) {
        return nz(str(m.get("customerId"))) + "|" + nz(str(m.get("productId"))) + "|" + nz(str(m.get("variantId")));
    }

    // ── Publishing ───────────────────────────────────────────────────────────

    private void publish(Map<String, Object> event) {
        try {
            // Outbox: published after the order-status update commits (AllocationCompletedConsumer tx)
            outbox.write(SELLER_SHIPPING_ORDERS_TOPIC, (String) event.get("sellerId"), event);
            log.info("Shipping order {} → seller {} ({} lines, release {}, ship-by {})",
                    event.get("orderId"), event.get("sellerId"),
                    ((List<?>) event.get("items")).size(), event.get("releaseDate"), event.get("shipByDate"));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish shipping order " + event.get("orderId"), ex);
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    static String str(Object o) {
        if (o == null) return null;
        String s = o.toString();
        return s.isBlank() ? null : s;
    }

    private static String upper(Object o) {
        String s = str(o);
        return s == null ? "" : s.toUpperCase();
    }

    static int intVal(Object o) {
        if (o instanceof Number n) return n.intValue();
        try { return o == null ? 0 : (int) Double.parseDouble(o.toString()); } catch (NumberFormatException e) { return 0; }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s; }
}
