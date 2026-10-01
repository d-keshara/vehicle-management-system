package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.InvoicePayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface InvoicePaymentRepository extends JpaRepository<InvoicePayment, Long> {

    List<InvoicePayment> findByInvoiceInvoiceIdOrderByPaidAtAsc(Long invoiceId);

    List<InvoicePayment> findByPaidAtBetweenOrderByPaidAtDesc(LocalDateTime from, LocalDateTime to);

    // A customer's payment history across all their bills.
    List<InvoicePayment> findByInvoiceCustomerUsernameOrderByPaidAtDesc(String customerUsername);
}
