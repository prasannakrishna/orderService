package com.bhagwat.scm.order.controller;

import com.bhagwat.scm.order.entity.CommunityOrderHeader;
import com.bhagwat.scm.order.repository.CommunityOrderHeaderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Which community and which subscription cycle a community order belongs to. The warehouse (wmsService) asks this when it prints a package label: its orders carry only the
 * community order id. Nothing about customers is returned. A cycle is "one order per community + frequency + cart close date" (see CommunityOrderHeader), so the cycle is named by its
 * frequency and cart close date; the order carries no cycle number.
 */
@RestController
@RequestMapping("/api/community-orders/ref")
@RequiredArgsConstructor
public class CommunityOrderRefController {
    private final CommunityOrderHeaderRepository headers;

    @GetMapping("/{communityOrderId}")
    public ResponseEntity<Map<String, Object>> ref(@PathVariable Long communityOrderId) {
        return headers.findById(communityOrderId).map(h -> ResponseEntity.ok(body(h))).orElseGet(() -> ResponseEntity.notFound().build());
    }

    static Map<String, Object> body(CommunityOrderHeader h) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("communityOrderId", h.getId());
        m.put("communityId", h.getCommunityId());
        m.put("cartType", h.getSubscriptionCartType() == null ? null : h.getSubscriptionCartType().name());
        m.put("cycleDate", h.getCartCheckoutDate() == null ? null : h.getCartCheckoutDate().toString());
        m.put("deliveryDate", h.getDeliveryDate() == null ? null : h.getDeliveryDate().toString());
        return m;
    }
}
