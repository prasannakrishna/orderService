package com.bhagwat.scm.order.outbox;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** Kafka event written in the same DB transaction as the order change it describes. */
@Entity
@Table(name = "order_outbox_events", indexes = @Index(name = "idx_order_outbox_status", columnList = "status, created_at"))
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class OrderOutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String topic;

    @Column(name = "message_key", length = 200)
    private String messageKey;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    /** PENDING → PUBLISHED, or DEAD_LETTER after max retries */
    @Column(nullable = false, length = 20)
    @Builder.Default
    private String status = "PENDING";

    @Column(name = "retry_count", nullable = false)
    @Builder.Default
    private int retryCount = 0;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
