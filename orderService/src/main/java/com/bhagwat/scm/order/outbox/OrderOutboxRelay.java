package com.bhagwat.scm.order.outbox;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

/**
 * Publishes committed outbox events every 2s, in order. An event is marked PUBLISHED only
 * after the broker acknowledges it; failures are retried, then parked as DEAD_LETTER.
 * Consumers are idempotent (deterministic shipping order ids, duplicate-order checks), so
 * the rare re-send after a crash between send and mark is safe.
 */
@Configuration
@EnableScheduling
@RequiredArgsConstructor
@Slf4j
public class OrderOutboxRelay {

    private static final int MAX_RETRIES = 10;

    private final OrderOutboxRepository repository;
    private final KafkaTemplate<String, String> stringKafkaTemplate;

    @Scheduled(fixedDelay = 2000)
    public void relay() {
        for (OrderOutboxEvent e : repository.findTop100ByStatusOrderByCreatedAtAsc("PENDING")) {
            try {
                // the event standard: the outbox row's id is the event id (the same on every retry), its creation time is when it happened
                String payload = EventStamp.stamp(e.getPayload(), "order-" + e.getId(), e.getCreatedAt() == null ? null : e.getCreatedAt().atZone(java.time.ZoneId.systemDefault()).toInstant(), null);
                stringKafkaTemplate.send(e.getTopic(), e.getMessageKey(), payload).get(10, TimeUnit.SECONDS);
                e.setStatus("PUBLISHED");
                e.setPublishedAt(LocalDateTime.now());
                e.setLastError(null);
                repository.save(e);
            } catch (Exception ex) {
                e.setRetryCount(e.getRetryCount() + 1);
                String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                e.setLastError(msg.length() > 500 ? msg.substring(0, 500) : msg);
                if (e.getRetryCount() >= MAX_RETRIES) {
                    e.setStatus("DEAD_LETTER");
                    log.error("Outbox event {} → DEAD_LETTER after {} attempts (topic={})", e.getId(), MAX_RETRIES, e.getTopic());
                }
                repository.save(e);
                break; // keep per-topic order: stop this round at the first failure
            }
        }
    }
}
