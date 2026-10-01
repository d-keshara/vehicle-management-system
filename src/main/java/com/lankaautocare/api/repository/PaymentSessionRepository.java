package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.PaymentSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentSessionRepository extends JpaRepository<PaymentSession, Long> {

    Optional<PaymentSession> findByToken(String token);

    List<PaymentSession> findByInvoiceIdAndStatus(Long invoiceId, String status);
}
