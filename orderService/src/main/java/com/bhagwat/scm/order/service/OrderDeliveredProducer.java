package com.bhagwat.scm.order.service;

import com.bhagwat.scm.order.entity.CustomerOrderHeader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Publishes the proof of delivery that the community platform needs: who received which product from which seller,
 * through which community. feedService turns it into a "review your purchase" slot, which is the only way to write a
 * verified review or to promote a product.
 *
 * Topic: order.delivered, key: orderId.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderDeliveredProducer {

    public static final String TOPIC = "order.delivered";

    private final KafkaTemplate<String, Object> kafkaTemplate;

    public void publish(CustomerOrderHeader order) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("productId", order.getProductId());
        item.put("variantId", order.getVariantId());
        item.put("sellerId", order.getSellerId());
        item.put("quantity", order.getQuantity());

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventType", "ORDER_DELIVERED");
        event.put("orderId", order.getOrderId());
        event.put("customerId", order.getCustomerId());
        event.put("communityId", order.getCommunityId());
        event.put("deliveredAt", Instant.now().toString());
        event.put("items", List.of(item));

        kafkaTemplate.send(TOPIC, order.getOrderId(), event);
        log.info("Published {} for order {} (customer {}, community {})",
                TOPIC, order.getOrderId(), order.getCustomerId(), order.getCommunityId());
    }
}
