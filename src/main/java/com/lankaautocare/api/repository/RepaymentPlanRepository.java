package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.RepaymentPlan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface RepaymentPlanRepository extends JpaRepository<RepaymentPlan, Long> {

    Optional<RepaymentPlan> findByInvoiceInvoiceId(Long invoiceId);
}
