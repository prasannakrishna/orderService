package com.bhagwat.scm.order.controller;

import com.bhagwat.scm.order.entity.SellerReplenishmentOrder;
import com.bhagwat.scm.order.service.SellerReplenishmentOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Manager-facing approval queue for seller replenishment requests
 * (OrderToStock from a warehouse, OrderToStore from a store) — the platform's
 * existing rule that these order types require manager sign-off before the
 * seller is notified.
 */
@RestController
@RequestMapping("/api/v1/orders/seller-replenishment")
@RequiredArgsConstructor
public class SellerReplenishmentOrderController {

    private final SellerReplenishmentOrderService service;

    @GetMapping("/pending")
    public ResponseEntity<List<SellerReplenishmentOrder>> listPending() {
        return ResponseEntity.ok(service.listPending());
    }

    @PostMapping("/{requestId}/approve")
    public ResponseEntity<SellerReplenishmentOrder> approve(
            @PathVariable String requestId,
            @RequestParam(required = false) String approvedBy) {
        return ResponseEntity.ok(service.approve(requestId, approvedBy));
    }

    @PostMapping("/{requestId}/reject")
    public ResponseEntity<SellerReplenishmentOrder> reject(
            @PathVariable String requestId,
            @RequestParam(required = false) String rejectedBy) {
        return ResponseEntity.ok(service.reject(requestId, rejectedBy));
    }
}
