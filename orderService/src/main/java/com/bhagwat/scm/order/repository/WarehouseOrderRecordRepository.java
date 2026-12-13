package com.bhagwat.scm.order.repository;
import com.bhagwat.scm.order.entity.WarehouseOrderRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
@Repository
public interface WarehouseOrderRecordRepository extends JpaRepository<WarehouseOrderRecord, String> {
}
