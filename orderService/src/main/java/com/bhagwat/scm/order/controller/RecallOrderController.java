package com.bhagwat.scm.order.controller;

import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.entity.RecallOrderHeader;
import com.bhagwat.scm.order.repository.RecallOrderHeaderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/v1/orders/recall")
@RequiredArgsConstructor
public class RecallOrderController {

    private final RecallOrderHeaderRepository recallOrderRepo;

    @PostMapping
    public ResponseEntity<RecallOrderHeader> createRecallOrder(@RequestBody RecallOrderHeader request) {
        log.info("createRecallOrder called with request={}", request);
        request.setOrderId(UUID.randomUUID().toString());
        request.setOrderStatus(OrderStatus.CREATED);
        return ResponseEntity.status(HttpStatus.CREATED).body(recallOrderRepo.save(request));
    }

    @GetMapping
    public ResponseEntity<List<RecallOrderHeader>> listRecallOrders(
            @RequestParam(required = false) String sellerId,
            @RequestParam(required = false) OrderStatus status) {
        log.info("listRecallOrders called with sellerId={}, status={}", sellerId, status);
        if (sellerId != null && status != null) {
            return ResponseEntity.ok(recallOrderRepo.findBySellerIdAndOrderStatus(sellerId, status));
        }
        if (sellerId != null) {
            return ResponseEntity.ok(recallOrderRepo.findBySellerId(sellerId));
        }
        if (status != null) {
            return ResponseEntity.ok(recallOrderRepo.findByOrderStatus(status));
        }
        return ResponseEntity.ok(recallOrderRepo.findAll());
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<RecallOrderHeader> getRecallOrder(@PathVariable String orderId) {
        log.info("getRecallOrder called with orderId={}", orderId);
        return recallOrderRepo.findById(orderId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PatchMapping("/{orderId}/status")
    public ResponseEntity<RecallOrderHeader> updateStatus(@PathVariable String orderId,
                                                           @RequestParam String status) {
        log.info("updateStatus called with orderId={}, status={}", orderId, status);
        var opt = recallOrderRepo.findById(orderId);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        RecallOrderHeader order = opt.get();
        try {
            order.setOrderStatus(OrderStatus.valueOf(status.toUpperCase()));
            return ResponseEntity.ok(recallOrderRepo.save(order));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @PatchMapping("/{orderId}/quantity-recalled")
    public ResponseEntity<RecallOrderHeader> updateQuantityRecalled(@PathVariable String orderId,
                                                                     @RequestParam int quantity) {
        log.info("updateQuantityRecalled called with orderId={}, quantity={}", orderId, quantity);
        var opt = recallOrderRepo.findById(orderId);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        RecallOrderHeader order = opt.get();
        order.setQuantityRecalled(order.getQuantityRecalled() + quantity);
        if (order.getQuantityRecalled() >= order.getQuantityToRecall()) {
            order.setOrderStatus(OrderStatus.DELIVERED);
        }
        return ResponseEntity.ok(recallOrderRepo.save(order));
    }
}
