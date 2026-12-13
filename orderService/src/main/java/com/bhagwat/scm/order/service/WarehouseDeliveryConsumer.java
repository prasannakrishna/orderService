package com.bhagwat.scm.order.service;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
/** The two warehouse events orderService follows: the packed lines of a WMS order and its delivery by a rider. See {@link WarehouseDeliveryService}. */
@Service
@RequiredArgsConstructor
@Slf4j
public class WarehouseDeliveryConsumer {
    private final WarehouseDeliveryService service;
    @KafkaListener(topics = "wms.order.packed", groupId = "orderService-wms-packed", containerFactory = "stringKafkaListenerContainerFactory")
    public void onPacked(String message) { service.onPacked(message); }
    @KafkaListener(topics = "delivery.order.delivered", groupId = "orderService-delivery-delivered", containerFactory = "stringKafkaListenerContainerFactory")
    public void onDelivered(String message) { service.onDelivered(message); }
}
