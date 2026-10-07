package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.PaymentSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentSessionRepository extends JpaRepository<PaymentSession, Long> {

    Optional<PaymentSession> findByToken(String token);

    List<PaymentSession> findByInvoiceIdAndStatus(Long invoiceId, String status);

    // Claims a checkout for one payment attempt: PENDING -> PROCESSING in a single
    // UPDATE, so of two simultaneous "Pay" clicks only the first gets 1 back.
    @Modifying
    @Transactional
    @Query("UPDATE PaymentSession s SET s.status = 'PROCESSING' WHERE s.sessionId = :id AND s.status = 'PENDING'")
    int claim(@Param("id") Long id);

    // Hands a claimed checkout back (form mistake) so the customer can try again.
    @Modifying
    @Transactional
    @Query("UPDATE PaymentSession s SET s.status = 'PENDING' WHERE s.sessionId = :id AND s.status = 'PROCESSING'")
    int release(@Param("id") Long id);
}
