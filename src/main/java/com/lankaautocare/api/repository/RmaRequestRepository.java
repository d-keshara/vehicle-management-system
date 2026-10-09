package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.RmaRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface RmaRequestRepository extends JpaRepository<RmaRequest, Long> {
    List<RmaRequest> findBySupplierId(Long supplierId);

    List<RmaRequest> findBySupplierIdIsNull();

    List<RmaRequest> findByFinancialStatus(String financialStatus);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM RmaRequest r WHERE r.id = :id")
    java.util.Optional<RmaRequest> findByIdForUpdate(@Param("id") Long id);
}
