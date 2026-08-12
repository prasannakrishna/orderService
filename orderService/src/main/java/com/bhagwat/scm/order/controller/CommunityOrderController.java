package com.bhagwat.scm.order.controller;

import com.bhagwat.scm.order.constant.CalendarUnit;
import com.bhagwat.scm.order.dto.CommunityOrderRequest;
import com.bhagwat.scm.order.entity.CommunityOrderHeader;
import com.bhagwat.scm.order.service.CommunityOrderAggregationService;
import com.bhagwat.scm.order.service.CommunityOrderAllocationService;
import com.bhagwat.scm.order.service.CommunityOrderService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/community-orders")
public class CommunityOrderController {

    private final CommunityOrderService communityOrderService;
    private final CommunityOrderAggregationService aggregationService;
    private final CommunityOrderAllocationService allocationService;

    @Autowired
    public CommunityOrderController(CommunityOrderService communityOrderService,
                                     CommunityOrderAggregationService aggregationService,
                                     CommunityOrderAllocationService allocationService) {
        this.communityOrderService = communityOrderService;
        this.aggregationService = aggregationService;
        this.allocationService = allocationService;
    }

    /**
     * Creates or updates a community order based on the composite key (communityId, cartType).
     * If the order exists, it updates existing lines or adds new ones.
     *
     * @param request The request body containing the order details.
     * @return A ResponseEntity with the created/updated order header.
     */
    @PostMapping
    public ResponseEntity<CommunityOrderHeader> createOrUpdateCommunityOrder(@RequestBody CommunityOrderRequest request) {
        log.info("createOrUpdateCommunityOrder called with communityId={}", request.getCommunityId());
        CommunityOrderHeader updatedOrder = communityOrderService.createOrUpdateOrder(request);
        return ResponseEntity.ok(updatedOrder);
    }

    @GetMapping("/{communityId}")
    public ResponseEntity<CommunityOrderHeader> getCommunityOrder(
            @PathVariable String communityId,
            @RequestParam("type") CalendarUnit type) {
        log.info("getCommunityOrder called with communityId={}, type={}", communityId, type);
        CommunityOrderHeader header = aggregationService.getAggregatedCommunityOrder(communityId, type);
        return ResponseEntity.ok(header);
    }

    /**
     * Allocate a community order:
     * - Iterates product lines → customer lines
     * - Allocates inventory (non-packaging first, then packaging with repacking)
     * - Creates shipping orders in sellerService
     *
     * POST /api/community-orders/{id}/allocate
     */
    @PostMapping("/{communityOrderHeaderId}/allocate")
    public ResponseEntity<Map<String, Object>> allocateOrder(@PathVariable Long communityOrderHeaderId) {
        log.info("allocateOrder called for communityOrderHeaderId={}", communityOrderHeaderId);
        return ResponseEntity.ok(allocationService.allocateOrder(communityOrderHeaderId));
    }
}