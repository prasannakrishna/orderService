package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.entity.CommunityOrderCustomerLine;
import com.bhagwat.scm.order.entity.CommunityOrderHeader;
import com.bhagwat.scm.order.entity.CommunityOrderProductLine;
import com.bhagwat.scm.order.repository.CommunityOrderHeaderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static com.bhagwat.scm.order.service.ShippingOrderPlanner.*;

/**
 * Consumes {@code allocation.completed} from allocationService:
 * updates the community order's allocation status per customer line, then hands
 * the confirmed reservations to {@link ShippingOrderPlanner}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AllocationCompletedConsumer {

    private final CommunityOrderHeaderRepository headerRepository;
    private final ShippingOrderPlanner planner;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "allocation.completed", groupId = "orderService-allocation-completed",
            containerFactory = "stringKafkaListenerContainerFactory")
    @Transactional
    @SuppressWarnings("unchecked")
    public void onAllocationCompleted(String message) {
        Map<String, Object> event;
        try {
            Map<String, Object> raw = objectMapper.readValue(message, Map.class);
            event = raw.get("payload") instanceof Map<?, ?> p ? (Map<String, Object>) p : raw;
        } catch (Exception e) {
            log.error("Unparseable allocation.completed message: {}", e.getMessage());
            return;
        }

        String runId = str(event.get("allocationRunId"));
        String headerId = str(event.get("communityOrderHeaderId"));
        List<Map<String, Object>> assignments = listOfMaps(event.get("assignments"));
        List<Map<String, Object>> lines = listOfMaps(event.get("lines"));

        Map<String, Integer> demandedByLine = new HashMap<>();
        Map<String, Map<String, Object>> lineByKey = new HashMap<>();
        for (Map<String, Object> l : lines) {
            String k = lineKey(l);
            demandedByLine.merge(k, intVal(l.get("demandedQty")), Integer::sum);
            lineByKey.put(k, l);
        }

        CommunityOrderHeader header = parseLong(headerId).flatMap(headerRepository::findById).orElse(null);
        if (header != null) {
            updateOrderStatus(header, runId, lineByKey);
        } else {
            log.warn("allocation.completed for unknown community order {} (run {}) — planning from event only", headerId, runId);
        }

        planner.planAndPublish(new CycleAllocation(
                runId,
                headerId,
                header != null ? header.getCommunityId() : str(event.get("communityId")),
                header != null && header.getSubscriptionCartType() != null
                        ? header.getSubscriptionCartType().name() : str(event.get("subscriptionCartType")),
                header != null && header.getShipByDate() != null ? header.getShipByDate() : date(event.get("shipByDate")),
                header != null && header.getDeliveryDate() != null ? header.getDeliveryDate() : date(event.get("deliveryDate")),
                assignments,
                demandedByLine));
    }

    private void updateOrderStatus(CommunityOrderHeader header, String runId, Map<String, Map<String, Object>> lineByKey) {
        LocalDateTime now = LocalDateTime.now();
        boolean anyAllocated = false;
        for (CommunityOrderProductLine pl : header.getProductLines()) {
            int allocated = 0, demanded = 0;
            for (CommunityOrderCustomerLine cl : pl.getCustomerLines()) {
                Map<String, Object> l = lineByKey.get(cl.getCustomerId() + "|" + pl.getProductId() + "|" + nzs(pl.getVariantId()));
                if (l == null) l = lineByKey.get(cl.getCustomerId() + "|" + pl.getProductId() + "|");
                if (l == null) continue;
                cl.setAllocationStatus(str(l.get("status")));
                cl.setAllocationRunId(runId);
                cl.setLastAllocationRunDate(now);
                allocated += intVal(l.get("allocatedQty"));
                demanded += intVal(l.get("demandedQty"));
            }
            if (demanded > 0) {
                pl.setAllocationRunId(runId);
                pl.setLastAllocationRunDate(now);
                pl.setAllocationStatus(allocated >= demanded ? "ALLOCATED" : allocated > 0 ? "PARTIALLY_ALLOCATED" : "UNALLOCATED");
            }
            anyAllocated |= allocated > 0;
        }
        if (anyAllocated) {
            header.setOrderStatus(OrderStatus.ALLOCATED);
        }
        headerRepository.save(header);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOfMaps(Object o) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (o instanceof List<?> list) for (Object x : list) if (x instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        return out;
    }

    private static Optional<Long> parseLong(String s) {
        try { return s == null ? Optional.empty() : Optional.of(Long.parseLong(s)); }
        catch (NumberFormatException e) { return Optional.empty(); }
    }

    private static LocalDate date(Object o) {
        String s = str(o);
        try { return s == null || s.length() < 10 ? null : LocalDate.parse(s.substring(0, 10)); }
        catch (Exception e) { return null; }
    }

    private static String nzs(String s) { return s == null ? "" : s; }
}
