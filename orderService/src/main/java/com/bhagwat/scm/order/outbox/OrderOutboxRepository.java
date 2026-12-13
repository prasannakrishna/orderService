package com.bhagwat.scm.order.outbox;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OrderOutboxRepository extends JpaRepository<OrderOutboxEvent, Long> {
    List<OrderOutboxEvent> findTop100ByStatusOrderByCreatedAtAsc(String status);
}
