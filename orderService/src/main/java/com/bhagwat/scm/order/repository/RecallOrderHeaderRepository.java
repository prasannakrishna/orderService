package com.bhagwat.scm.order.repository;

import com.bhagwat.scm.order.common.OrderStatus;
import com.bhagwat.scm.order.entity.RecallOrderHeader;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface RecallOrderHeaderRepository extends JpaRepository<RecallOrderHeader, String> {
    List<RecallOrderHeader> findBySellerId(String sellerId);
    List<RecallOrderHeader> findByOrderStatus(OrderStatus status);
    List<RecallOrderHeader> findByProductId(String productId);
    List<RecallOrderHeader> findBySellerIdAndOrderStatus(String sellerId, OrderStatus status);
}
