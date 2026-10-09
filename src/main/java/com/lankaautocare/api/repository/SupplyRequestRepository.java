package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.SupplyRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SupplyRequestRepository extends JpaRepository<SupplyRequest, Long> {
    List<SupplyRequest> findBySupplierName(String supplierName);

    List<SupplyRequest> findBySupplierId(Long supplierId);

    List<SupplyRequest> findBySupplierIdIsNull();

    // Open purchase orders (placed or on the way) — counted as "on order" for low-stock suggestions.
    List<SupplyRequest> findByStatusIn(List<String> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM SupplyRequest r WHERE r.id = :id")
    java.util.Optional<SupplyRequest> findByIdForUpdate(@Param("id") Long id);
}
