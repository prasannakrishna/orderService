package com.bhagwat.scm.order.controller;

import com.bhagwat.scm.order.entity.CustomerOrderHeader;
import com.bhagwat.scm.order.repository.CustomerOrderHeaderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class CustomerOrderController {

    private final CustomerOrderHeaderRepository customerOrderHeaderRepository;
    private final MongoTemplate mongoTemplate;
    private final com.bhagwat.scm.order.service.OrderDeliveredProducer orderDeliveredProducer;

    @GetMapping("/customer/{customerId}")
    public ResponseEntity<List<CustomerOrderHeader>> getOrdersByCustomer(@PathVariable String customerId) {
        log.info("getOrdersByCustomer called with customerId={}", customerId);
        return ResponseEntity.ok(customerOrderHeaderRepository.findByCustomerId(customerId));
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<CustomerOrderHeader> getOrderById(@PathVariable String orderId) {
        log.info("getOrderById called with orderId={}", orderId);
        return customerOrderHeaderRepository.findById(orderId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PatchMapping("/{orderId}/status")
    public ResponseEntity<CustomerOrderHeader> updateStatus(@PathVariable String orderId,
                                                             @RequestParam String status) {
        log.info("updateStatus called with orderId={}, status={}", orderId, status);
        return (ResponseEntity<CustomerOrderHeader>) customerOrderHeaderRepository.findById(orderId).map(order -> {
            try {
                com.bhagwat.scm.order.common.OrderStatus previous = order.getOrderStatus();
                com.bhagwat.scm.order.common.OrderStatus next =
                        com.bhagwat.scm.order.common.OrderStatus.valueOf(status.toUpperCase());
                order.setOrderStatus(next);
                CustomerOrderHeader saved = customerOrderHeaderRepository.save(order);
                // Proof of delivery for the community platform: sent once, on the first move to DELIVERED.
                if (next == com.bhagwat.scm.order.common.OrderStatus.DELIVERED
                        && previous != com.bhagwat.scm.order.common.OrderStatus.DELIVERED) {
                    try {
                        orderDeliveredProducer.publish(saved);
                    } catch (Exception e) {
                        // The status change is saved; a lost event only delays the review slot.
                        log.error("Could not publish order.delivered for order {}: {}", orderId, e.getMessage());
                    }
                }
                return ResponseEntity.ok(saved);
            } catch (IllegalArgumentException e) {
                return ResponseEntity.<CustomerOrderHeader>badRequest().build();
            }
        }).orElse(ResponseEntity.notFound().build());
    }
}
