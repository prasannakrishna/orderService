package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.entity.CommunityOrderHeader;
import com.bhagwat.scm.order.repository.CommunityOrderHeaderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Manual (re-)trigger of allocation for a community order.
 *
 * <p>allocationService is the only allocator and orderService's
 * {@link ShippingOrderPlanner} is the only creator of seller shipping orders.
 * This endpoint therefore does neither itself: it (re-)publishes the order to
 * {@code community-orders}, exactly like checkout does. Results come back on
 * {@code allocation.completed}. Shipping order ids are deterministic, so a
 * re-delivered event merges into the existing shipping orders instead of duplicating them.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CommunityOrderAllocationService {

    private final CommunityOrderHeaderRepository headerRepository;
    private final CommunityOrderProducer communityOrderProducer;

    @Transactional
    public Map<String, Object> allocateOrder(Long communityOrderHeaderId) {
        CommunityOrderHeader header = headerRepository.findById(communityOrderHeaderId)
                .orElseThrow(() -> new RuntimeException("Community order not found: " + communityOrderHeaderId));
        OrderStatus status = header.getOrderStatus();
        // ALLOCATED orders are not re-run: their stock is already reserved. Unfilled
        // demand is re-attempted by allocationService's ShortageRetryService instead.
        if (status != OrderStatus.CREATED && status != OrderStatus.RELEASED) {
            throw new IllegalStateException("Order " + communityOrderHeaderId
                    + " cannot be (re-)allocated in status " + status
                    + (status == OrderStatus.ALLOCATED ? " — shortages are retried by allocationService" : ""));
        }
        if (status == OrderStatus.CREATED) {
            header.setOrderStatus(OrderStatus.RELEASED);
            headerRepository.save(header);
        }
        communityOrderProducer.publishCommunityOrder(header);
        log.info("Allocation (re-)triggered for community order {} community={}",
                communityOrderHeaderId, header.getCommunityId());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("communityOrderHeaderId", communityOrderHeaderId);
        response.put("communityId", header.getCommunityId());
        response.put("status", "ALLOCATION_REQUESTED");
        response.put("note", "Allocation runs asynchronously; shipping orders are created on allocation.completed");
        return response;
    }
}
