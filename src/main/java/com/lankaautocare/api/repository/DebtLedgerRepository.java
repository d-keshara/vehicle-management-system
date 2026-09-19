package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.DebtLedger;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface DebtLedgerRepository extends JpaRepository<DebtLedger, Long> {

    // ENTERPRISE FIX: Custom query to directly fetch a specific supplier's master ledger.
    // This eliminates the need for expensive `.findAll()` list filtering in memory.
    Optional<DebtLedger> findBySupplierID(String supplierID);
}