package com.bhagwat.scm.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ShippingOrderPlannerTest {

    private final com.bhagwat.scm.order.outbox.OrderOutbox outbox = mock(com.bhagwat.scm.order.outbox.OrderOutbox.class);
    private final ShippingOrderPlanner planner = new ShippingOrderPlanner(outbox);

    private static Map<String, Object> assignment(String corr, String customer, String product, String seller,
                                                  String sourceType, String location, String cluster, int qty) {
        Map<String, Object> a = new HashMap<>();
        a.put("correlationId", corr);
        a.put("customerId", customer);
        a.put("productId", product);
        a.put("sellerId", seller);
        a.put("sourceType", sourceType);
        a.put("locationId", location);
        a.put("clusterId", cluster);
        a.put("qty", qty);
        return a;
    }

    private ShippingOrderPlanner.CycleAllocation cycle(List<Map<String, Object>> assignments,
                                                       Map<String, Integer> demanded, String freq, LocalDate shipBy) {
        return new ShippingOrderPlanner.CycleAllocation("CO-42", "42", "comm-1", freq,
                shipBy, shipBy.plusDays(2), assignments, demanded);
    }

    @Test
    void consolidatesPerSellerLocationClusterAndSkipsStoreSources() throws Exception {
        LocalDate shipBy = LocalDate.now().plusDays(5);
        List<Map<String, Object>> as = List.of(
                assignment("c1", "cust-1", "milk", "seller-A", "SELLER_FACILITY", "fac-1", "560", 2),
                assignment("c2", "cust-2", "milk", "seller-A", "SELLER_FACILITY", "fac-1", "560", 1),
                assignment("c3", "cust-3", "curd", "seller-A", "SELLER_FACILITY", "fac-1", "560", 4),
                assignment("c4", "cust-4", "milk", "seller-A", "SELLER_FACILITY", "fac-1", "561", 1),  // other cluster
                assignment("c5", "cust-5", "milk", "seller-A", "STORE", "store-1", "560", 3));         // not seller work

        List<Map<String, Object>> events = planner.planAndPublish(cycle(as, Map.of(), "WEEK", shipBy));

        assertThat(events).hasSize(2);
        Map<String, Object> cluster560 = events.stream()
                .filter(e -> e.get("destinationName").toString().contains("560")).findFirst().orElseThrow();
        assertThat((List<?>) cluster560.get("items")).hasSize(3);
        assertThat(cluster560.get("orderType")).isEqualTo("COMMUNITY_ORDER");
        assertThat(cluster560.get("sourceType")).isEqualTo("SELLER_FACILITY");
        assertThat(cluster560.get("packMode")).isEqualTo("PER_CUSTOMER");
        verify(outbox, times(2)).write(eq("seller.shipping-orders"), eq("seller-A"), any());
    }

    @Test
    void shippingOrderIdIsDeterministicSoRedeliveryMerges() {
        LocalDate shipBy = LocalDate.now().plusDays(3);
        List<Map<String, Object>> as = List.of(
                assignment("c1", "cust-1", "milk", "seller-A", "SELLER_FACILITY", "fac-1", "560", 2));
        String first = (String) planner.planAndPublish(cycle(as, Map.of(), "WEEK", shipBy)).get(0).get("orderId");
        String second = (String) planner.planAndPublish(cycle(as, Map.of(), "WEEK", shipBy)).get(0).get("orderId");
        assertThat(first).isEqualTo(second).startsWith("SO-42-");
    }

    @Test
    void marksPartialWhenDemandExceedsReservation() {
        LocalDate shipBy = LocalDate.now().plusDays(3);
        List<Map<String, Object>> as = List.of(
                assignment("c1", "cust-1", "milk", "seller-A", "SELLER_FACILITY", "fac-1", "560", 2));
        Map<String, Integer> demanded = Map.of("cust-1|milk|", 5);

        Map<String, Object> event = planner.planAndPublish(cycle(as, demanded, "WEEK", shipBy)).get(0);

        assertThat(event.get("allocationStatus")).isEqualTo("PARTIALLY_ALLOCATED");
        @SuppressWarnings("unchecked")
        Map<String, Object> item = ((List<Map<String, Object>>) event.get("items")).get(0);
        assertThat(item.get("qty")).isEqualTo(2);
        assertThat(item.get("demandedQty")).isEqualTo(5);
    }

    @Test
    void releaseDateIsShipByMinusHandlingNeverPastAndImmediateForDaily() {
        LocalDate today = LocalDate.now();
        assertThat(ShippingOrderPlanner.releaseDate("WEEK", today.plusDays(5), false)).isEqualTo(today.plusDays(4));
        assertThat(ShippingOrderPlanner.releaseDate("WEEK", today.plusDays(5), true)).isEqualTo(today.plusDays(3));
        assertThat(ShippingOrderPlanner.releaseDate("WEEK", today, false)).isEqualTo(today);
        assertThat(ShippingOrderPlanner.releaseDate("DAY", today.plusDays(5), false)).isEqualTo(today);
    }
}
