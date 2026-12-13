package com.bhagwat.scm.order.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * ddl-auto=update never drops constraints. Removes the old unique key on
 * community_order_headers(community_id, subscription_cart_type) — which blocked every
 * subscription cycle after the first — and ensures the per-cycle key exists.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CommunityOrderCycleKeyInitializer {

    private final JdbcTemplate jdbc;

    @EventListener(ApplicationReadyEvent.class)
    public void ensureCycleKey() {
        try {
            List<String> stale = jdbc.queryForList("""
                    SELECT c.conname FROM pg_constraint c
                    WHERE c.conrelid = 'community_order_headers'::regclass AND c.contype = 'u'
                      AND pg_get_constraintdef(c.oid) = 'UNIQUE (community_id, subscription_cart_type)'
                    """, String.class);
            for (String con : stale) {
                jdbc.execute("ALTER TABLE community_order_headers DROP CONSTRAINT \"" + con + "\"");
            }
            jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_community_order_cycle_idx "
                    + "ON community_order_headers (community_id, subscription_cart_type, cart_checkout_date)");
            log.info("Community order cycle key ensured (dropped {} stale per-frequency key(s))", stale.size());
        } catch (Exception e) {
            log.warn("Community order key migration failed: {}", e.getMessage());
        }
    }
}
