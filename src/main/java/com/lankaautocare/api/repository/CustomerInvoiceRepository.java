package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.CustomerInvoice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface CustomerInvoiceRepository extends JpaRepository<CustomerInvoice, Long> {

    Optional<CustomerInvoice> findBySourceTypeAndSourceId(String sourceType, Long sourceId);

    @org.springframework.data.jpa.repository.Query("select i.sourceId from CustomerInvoice i where i.sourceType = :sourceType")
    List<Long> findSourceIdsBySourceType(String sourceType);

    Optional<CustomerInvoice> findByInvoiceNumber(String invoiceNumber);

    List<CustomerInvoice> findByStatusInOrderByIssuedAtAsc(Collection<String> statuses);

    List<CustomerInvoice> findTop300ByOrderByIssuedAtDesc();

    List<CustomerInvoice> findByCustomerUsernameOrderByIssuedAtDesc(String customerUsername);
}
