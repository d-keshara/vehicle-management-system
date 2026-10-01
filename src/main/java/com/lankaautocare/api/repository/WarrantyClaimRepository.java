package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.WarrantyClaim;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface WarrantyClaimRepository extends JpaRepository<WarrantyClaim, Long> {

    List<WarrantyClaim> findByInvoiceIdAndPartCode(Long invoiceId, String partCode);

    List<WarrantyClaim> findTop200ByOrderByClaimIdDesc();
}
