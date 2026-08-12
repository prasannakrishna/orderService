package com.bhagwat.scm.order.controller;

import com.bhagwat.scm.order.dto.OrderLineRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/order-lines")
public class OrderLineController {


    @PostMapping("/{orderId}")
    public String addOrderLine(@PathVariable String orderId, @RequestBody OrderLineRequest request) {
        log.info("addOrderLine called with orderId={}, request={}", orderId, request);
        String lineId = UUID.randomUUID().toString();
        return lineId;
    }
}

