package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.AccountsPayable;
import org.springframework.data.jpa.repository.JpaRepository;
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
}
