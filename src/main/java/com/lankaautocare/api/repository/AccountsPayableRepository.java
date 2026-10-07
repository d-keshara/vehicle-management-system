package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.AccountsPayable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AccountsPayableRepository extends JpaRepository<AccountsPayable, Long> {

    // Custom query so the Manager dashboard can instantly pull up all outstanding debts
    List<AccountsPayable> findByStatusNot(String status);

    // Custom query to find invoices by a specific supplier
    List<AccountsPayable> findBySupplierName(String supplierName);

    List<AccountsPayable> findBySupplierId(Long supplierId);

    List<AccountsPayable> findBySupplierIdIsNull();

    // Row lock for payments: two payments at once can't both pass the balance check.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM AccountsPayable a WHERE a.invoiceId = :id")
    java.util.Optional<AccountsPayable> findByIdForUpdate(@Param("id") Long id);
}
