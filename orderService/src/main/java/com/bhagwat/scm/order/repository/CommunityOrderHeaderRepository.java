package com.bhagwat.scm.order.repository;

import com.bhagwat.scm.order.constant.CalendarUnit;
import com.bhagwat.scm.order.entity.CommunityOrderHeader;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CommunityOrderHeaderRepository extends JpaRepository<CommunityOrderHeader, Long> {
    /** Latest cycle for a community + frequency. */
    Optional<CommunityOrderHeader> findFirstByCommunityIdAndSubscriptionCartTypeOrderByCartCheckoutDateDesc(String communityId, CalendarUnit type);

    /** One community order per community + frequency + cart close (checkout) date. */
    Optional<CommunityOrderHeader> findFirstByCommunityIdAndSubscriptionCartTypeAndCartCheckoutDate(
            String communityId, CalendarUnit type, java.time.LocalDate cartCheckoutDate);
}

