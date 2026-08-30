package com.bhagwat.scm.order.repository;

import com.bhagwat.scm.order.entity.SellerReplenishmentOrder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SellerReplenishmentOrderRepository extends JpaRepository<SellerReplenishmentOrder, String> {
    List<SellerReplenishmentOrder> findByStatus(String status);
}
