package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.entity.CommunityOrderCustomerLine;
import com.bhagwat.scm.order.entity.CommunityOrderHeader;
import com.bhagwat.scm.order.entity.CommunityOrderProductLine;
import com.bhagwat.scm.order.repository.CommunityOrderCustomerLineRepository;
import com.bhagwat.scm.order.repository.CommunityOrderHeaderRepository;
import com.bhagwat.scm.order.repository.CommunityOrderProductLineRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Orchestrates community order allocation using the batch allocation engine.
 *
 * Instead of calling inventoryService per customer line (O(N) REST calls),
 * this builds a flat list of all demand lines and sends them in ONE batch
 * to the BatchAllocationEngine which processes in parallel partitions.
 *
 * Flow:
 * 1. Load community order with all product lines and customer lines
 * 2. Flatten into DemandLine list
 * 3. Send to allocationService /api/v1/allocation/run (single REST call)
 * 4. Process allocation results
 * 5. Create shipping orders in sellerService (batched by product)
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CommunityOrderAllocationService {

    private final CommunityOrderHeaderRepository headerRepository;
    private final CommunityOrderProductLineRepository productLineRepository;
    private final CommunityOrderCustomerLineRepository customerLineRepository;

    @Value("${allocation-service.base-url:http://localhost:8098}")
    private String allocationServiceUrl;

    @Value("${seller-service.base-url:http://localhost:8124}")
    private String sellerServiceUrl;

    private final RestTemplate restTemplate = new RestTemplate();

    /**
     * Allocate a community order using batch engine.
     * ONE REST call to inventoryService instead of N calls per customer.
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> allocateOrder(Long communityOrderHeaderId) {
        CommunityOrderHeader header = headerRepository.findById(communityOrderHeaderId)
                .orElseThrow(() -> new RuntimeException("Community order not found: " + communityOrderHeaderId));

        if (header.getOrderStatus() != OrderStatus.RELEASED && header.getOrderStatus() != OrderStatus.CREATED) {
            throw new RuntimeException("Order must be in CREATED or RELEASED status, current: " + header.getOrderStatus());
        }

        long startTime = System.currentTimeMillis();
        String runId = "ALLOC-" + communityOrderHeaderId + "-" + UUID.randomUUID().toString().substring(0, 6);

        log.info("Starting batch allocation for order {}, community={}", communityOrderHeaderId, header.getCommunityId());

        // 1. FLATTEN: Build demand lines from all product lines → customer lines
        List<Map<String, Object>> demandLines = new ArrayList<>();

        for (CommunityOrderProductLine productLine : header.getProductLines()) {
            for (CommunityOrderCustomerLine customerLine : productLine.getCustomerLines()) {
                int qty = customerLine.getOrderQuantity() != null ? customerLine.getOrderQuantity() : 0;
                if (qty <= 0) continue;

                Map<String, Object> line = new LinkedHashMap<>();
                line.put("communityId", header.getCommunityId());
                line.put("communityOrderHeaderId", String.valueOf(communityOrderHeaderId));
                line.put("orderId", String.valueOf(communityOrderHeaderId));
                line.put("customerId", customerLine.getCustomerId());
                line.put("productId", productLine.getProductId());
                line.put("sellerId", productLine.getSellerId());
                line.put("variantId", productLine.getVariantId());
                line.put("quantity", qty);
                line.put("isSubscription", true);
                line.put("priority", 1);
                line.put("addressId", customerLine.getAddressId());
                demandLines.add(line);
            }
        }

        if (demandLines.isEmpty()) {
            return Map.of("error", "No demand lines to allocate");
        }

        log.info("Flattened {} demand lines for batch allocation", demandLines.size());

        // 2. SINGLE CALL to batch allocation engine
        Map<String, Object> batchRequest = new LinkedHashMap<>();
        batchRequest.put("allocationRunId", runId);
        batchRequest.put("demandLines", demandLines);

        Map<String, Object> allocationResult;
        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(
                    allocationServiceUrl + "/api/v1/allocation/run",
                    batchRequest, Map.class);
            allocationResult = response.getBody() != null ? response.getBody() : Collections.emptyMap();
        } catch (Exception e) {
            log.error("Batch allocation failed: {}", e.getMessage());
            return Map.of("error", "Allocation engine call failed: " + e.getMessage());
        }

        // 3. UPDATE order status
        header.setOrderStatus(OrderStatus.ALLOCATED);
        headerRepository.save(header);

        // 4. UPDATE product lines
        for (CommunityOrderProductLine pl : header.getProductLines()) {
            pl.setAllocationStatus("ALLOCATED");
            pl.setAllocationRunId(runId);
            pl.setLastAllocationRunDate(LocalDateTime.now());
            productLineRepository.save(pl);
        }

        // 5. CREATE shipping orders (one per product+seller)
        List<Map<String, Object>> shippingOrders = new ArrayList<>();
        Map<String, List<Map<String, Object>>> linesByProduct = demandLines.stream()
                .collect(Collectors.groupingBy(d -> d.get("productId") + "|" + d.get("sellerId")));

        for (Map.Entry<String, List<Map<String, Object>>> entry : linesByProduct.entrySet()) {
            String[] parts = entry.getKey().split("\\|", 2);
            List<Map<String, Object>> customerLines = entry.getValue();

            int totalQty = customerLines.stream()
                    .mapToInt(l -> (int) l.getOrDefault("quantity", 0)).sum();

            Map<String, Object> shipReq = new LinkedHashMap<>();
            shipReq.put("shippingOrderId", "SO-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            shipReq.put("productId", parts[0]);
            shipReq.put("sellerId", parts[1]);
            shipReq.put("communityId", header.getCommunityId());
            shipReq.put("communityOrderHeaderId", String.valueOf(communityOrderHeaderId));
            shipReq.put("orderDate", LocalDate.now().toString());
            shipReq.put("allocatedDate", LocalDate.now().toString());
            shipReq.put("shipByDate", header.getShipByDate() != null ? header.getShipByDate().toString() : LocalDate.now().plusDays(3).toString());
            shipReq.put("totalShippingQty", totalQty);

            List<Map<String, Object>> shipLines = customerLines.stream().map(cl -> {
                Map<String, Object> sl = new LinkedHashMap<>();
                sl.put("variantId", cl.get("variantId"));
                sl.put("customerId", cl.get("customerId"));
                sl.put("shippingQuantity", cl.get("quantity"));
                sl.put("communityId", header.getCommunityId());
                sl.put("customerAddress", cl.get("addressId"));
                sl.put("orderDate", LocalDate.now().toString());
                sl.put("allocatedDate", LocalDate.now().toString());
                sl.put("shipByDate", header.getShipByDate() != null ? header.getShipByDate().toString() : LocalDate.now().plusDays(3).toString());
                sl.put("deliverByDate", header.getDeliveryDate() != null ? header.getDeliveryDate().toString() : LocalDate.now().plusDays(7).toString());
                return sl;
            }).collect(Collectors.toList());
            shipReq.put("lines", shipLines);

            try {
                ResponseEntity<Map> shipResp = restTemplate.postForEntity(
                        sellerServiceUrl + "/api/shipping-orders", shipReq, Map.class);
                shippingOrders.add(shipResp.getBody());
            } catch (Exception e) {
                log.warn("Shipping order creation failed for product {}: {}", parts[0], e.getMessage());
            }
        }

        long duration = System.currentTimeMillis() - startTime;

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("communityOrderHeaderId", communityOrderHeaderId);
        response.put("allocationRunId", runId);
        response.put("totalDemandLines", demandLines.size());
        response.put("allocationResult", allocationResult);
        response.put("shippingOrders", shippingOrders);
        response.put("durationMs", duration);

        log.info("Order {} allocation complete in {}ms: {} demand lines, {} shipping orders",
                communityOrderHeaderId, duration, demandLines.size(), shippingOrders.size());

        return response;
    }
}
