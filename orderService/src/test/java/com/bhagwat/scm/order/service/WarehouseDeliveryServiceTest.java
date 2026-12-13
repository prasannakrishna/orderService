package com.bhagwat.scm.order.service;
import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.entity.*;
import com.bhagwat.scm.order.outbox.OrderOutbox;
import com.bhagwat.scm.order.repository.CommunityOrderHeaderRepository;
import com.bhagwat.scm.order.repository.WarehouseOrderRecordRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A rider's delivery of a warehouse order reaches the customer's lines of the community order: once, in part when the warehouse sent part, and only for orders we know. */
class WarehouseDeliveryServiceTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private CommunityOrderHeaderRepository headers;
    private WarehouseOrderRecordRepository records;
    private OrderOutbox outbox;
    private WarehouseDeliveryService service;
    private final Map<String, WarehouseOrderRecord> store = new HashMap<>();
    private CommunityOrderHeader header;
    private CommunityOrderCustomerLine a1, a2, b1;   // customer A has two lines, customer B one

    @BeforeEach
    void setUp() {
        headers = mock(CommunityOrderHeaderRepository.class);
        records = mock(WarehouseOrderRecordRepository.class);
        outbox = mock(OrderOutbox.class);
        service = new WarehouseDeliveryService(records, headers, outbox, json);
        when(records.findById(anyString())).thenAnswer(i -> Optional.ofNullable(store.get(i.<String>getArgument(0))));
        when(records.save(any())).thenAnswer(i -> { WarehouseOrderRecord r = i.getArgument(0); store.put(r.getWmsOrderId(), r); return r; });
        header = CommunityOrderHeader.builder().id(104L).orderStatus(OrderStatus.ALLOCATED).communityId("C1").build();
        CommunityOrderProductLine p1 = CommunityOrderProductLine.builder().productLineId(1L).header(header).sellerId("S1").productId("P1").variantId("V1").build();
        CommunityOrderProductLine p2 = CommunityOrderProductLine.builder().productLineId(2L).header(header).sellerId("S2").productId("P2").variantId("V2").build();
        a1 = line(10L, p1, "A", "P1", "V1", 4);
        a2 = line(11L, p2, "A", "P2", "V2", 2);
        b1 = line(12L, p1, "B", "P1", "V1", 4);
        p1.getCustomerLines().addAll(List.of(a1, b1));
        p2.getCustomerLines().add(a2);
        header.getProductLines().addAll(List.of(p1, p2));
        when(headers.findById(104L)).thenReturn(Optional.of(header));
        when(headers.existsById(104L)).thenReturn(true);
    }
    private static CommunityOrderCustomerLine line(long id, CommunityOrderProductLine pl, String customer, String product, String variant, int qty) {
        return CommunityOrderCustomerLine.builder().customerLineId(id).productLine(pl).customerId(customer).productId(product).variantId(variant).addressId("ad").clusterId("cl").orderQuantity(qty).build();
    }
    private static String packed(String order, String customer, String lines) {
        return "{\"order_id\":\"" + order + "\",\"community_order_id\":\"104\",\"customer_id\":\"" + customer + "\",\"lines\":" + lines + "}";
    }
    private static String delivered(String order, String customer) {
        return "{\"orderId\":\"" + order + "\",\"communityOrderId\":\"104\",\"customerId\":\"" + customer + "\",\"deliveredAt\":\"2026-12-11T10:00:00Z\"}";
    }
    private static final String B_LINE = "[{\"order_line_id\":1,\"sku\":\"K1\",\"qty_packed\":4,\"product_id\":\"P1\",\"variant_id\":\"V1\"}]";
    private static final String B_LINE_NO_IDS = "[{\"order_line_id\":1,\"sku\":\"K1\",\"qty_packed\":4}]";

    @Test
    void aDeliveredOrderMarksTheCustomersLineDeliveredAndTellsTheCartOnce() throws Exception {
        service.onPacked(packed("W1", "B", B_LINE_NO_IDS));          // the customer has one line: no product id needed
        assertNull(b1.getDeliveredQuantity());
        service.onDelivered(delivered("W1", "B"));
        assertEquals(4, b1.getDeliveredQuantity());
        assertNull(a1.getDeliveredQuantity());
        ArgumentCaptor<Object> ev = ArgumentCaptor.forClass(Object.class);
        verify(outbox).write(eq("community-order.customer-delivered"), eq("W1"), ev.capture());
        JsonNode n = json.valueToTree(ev.getValue());
        assertEquals("customer-delivered:W1", n.get("eventId").asText());
        assertEquals("B", n.get("customerId").asText());
        assertEquals("S1", n.get("items").get(0).get("sellerId").asText());
        assertEquals(4, n.get("items").get(0).get("quantity").asInt());
        assertEquals(OrderStatus.ALLOCATED, header.getOrderStatus());   // A's lines are still open
    }
    @Test
    void theTwoEventsMayComeInEitherOrder() {
        service.onDelivered(delivered("W1", "B"));
        assertNull(b1.getDeliveredQuantity());
        service.onPacked(packed("W1", "B", B_LINE));
        assertEquals(4, b1.getDeliveredQuantity());
    }
    @Test
    void aReplayChangesNothing() {
        service.onPacked(packed("W1", "B", B_LINE));
        service.onDelivered(delivered("W1", "B"));
        service.onDelivered(delivered("W1", "B"));
        service.onPacked(packed("W1", "B", B_LINE));
        assertEquals(4, b1.getDeliveredQuantity());
        verify(outbox, times(1)).write(anyString(), anyString(), any());
    }
    @Test
    void aPartlySuppliedLineStaysPartlyDeliveredAndTheOrderIsNotDelivered() {
        service.onPacked(packed("W1", "B", "[{\"order_line_id\":1,\"sku\":\"K1\",\"qty_packed\":1,\"product_id\":\"P1\",\"variant_id\":\"V1\"}]"));
        service.onDelivered(delivered("W1", "B"));
        assertEquals(1, b1.getDeliveredQuantity());
        assertTrue(b1.getDeliveredQuantity() < b1.getOrderQuantity());
        assertEquals(OrderStatus.ALLOCATED, header.getOrderStatus());
    }
    @Test
    void theOrderIsDeliveredWhenEveryLineIsDeliveredInFull() {
        service.onPacked(packed("W1", "B", B_LINE));
        service.onPacked(packed("W2", "A", "[{\"order_line_id\":1,\"sku\":\"K1\",\"qty_packed\":4,\"product_id\":\"P1\",\"variant_id\":\"V1\"},{\"order_line_id\":2,\"sku\":\"K2\",\"qty_packed\":2,\"product_id\":\"P2\",\"variant_id\":\"V2\"}]"));
        service.onDelivered(delivered("W1", "B"));
        assertEquals(OrderStatus.ALLOCATED, header.getOrderStatus());
        service.onDelivered(delivered("W2", "A"));
        assertEquals(4, a1.getDeliveredQuantity());
        assertEquals(2, a2.getDeliveredQuantity());
        assertEquals(OrderStatus.DELIVERED, header.getOrderStatus());
    }
    @Test
    void aLineWithoutAProductIdIsNotGuessedWhenTheCustomerHasSeveral() {
        service.onPacked(packed("W2", "A", B_LINE_NO_IDS));
        service.onDelivered(delivered("W2", "A"));
        assertNull(a1.getDeliveredQuantity());
        assertNull(a2.getDeliveredQuantity());
        verify(outbox, never()).write(anyString(), anyString(), any());
    }
    @Test
    void anUnknownCommunityOrderIsIgnored() {
        service.onDelivered(delivered("W9", "B").replace("104", "999"));
        service.onPacked(packed("W9", "B", B_LINE).replace("\"104\"", "\"999\""));
        verify(records, never()).save(any());
        verify(outbox, never()).write(anyString(), anyString(), any());
    }
    @Test
    void anEventWithoutOrderCustomerOrCommunityOrderIsIgnored() {
        service.onDelivered("{\"orderId\":\"W1\"}");
        service.onDelivered("not json");
        service.onPacked("{}");
        verify(records, never()).save(any());
    }
    @Test
    void deliveryIsNeverBeyondTheQuantityOrdered() {
        service.onPacked(packed("W1", "B", B_LINE.replace("\"qty_packed\":4", "\"qty_packed\":9")));
        service.onDelivered(delivered("W1", "B"));
        assertEquals(4, b1.getDeliveredQuantity());
    }
}
