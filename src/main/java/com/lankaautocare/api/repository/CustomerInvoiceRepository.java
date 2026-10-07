package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.CustomerInvoice;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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

    // Row lock for warranty claims: two claims on one bill at once can't both pass
    // the "units still claimable" check.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT i FROM CustomerInvoice i WHERE i.invoiceNumber = :invoiceNumber")
    Optional<CustomerInvoice> findByInvoiceNumberForUpdate(@org.springframework.data.repository.query.Param("invoiceNumber") String invoiceNumber);

    // Row lock for taking a payment: a second payment on the same bill waits, then
    // sees it already paid (instead of both racing into a database deadlock).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT i FROM CustomerInvoice i WHERE i.invoiceId = :id")
    Optional<CustomerInvoice> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") Long id);

    List<CustomerInvoice> findByStatusInOrderByIssuedAtAsc(Collection<String> statuses);

    List<CustomerInvoice> findTop300ByOrderByIssuedAtDesc();

    List<CustomerInvoice> findByCustomerUsernameOrderByIssuedAtDesc(String customerUsername);
}
