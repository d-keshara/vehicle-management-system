package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.LoyaltyTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface LoyaltyTransactionRepository extends JpaRepository<LoyaltyTransaction, Long> {

    List<LoyaltyTransaction> findByCustomerCustomerIDOrderByCreatedAtDesc(Long customerId);

    List<LoyaltyTransaction> findTop25ByOrderByCreatedAtDesc();

    boolean existsByBookingIdAndType(Long bookingId, String type);

    Optional<LoyaltyTransaction> findFirstByFuelSaleIdAndType(Long fuelSaleId, String type);

    @Query("SELECT COALESCE(SUM(t.points), 0) FROM LoyaltyTransaction t WHERE t.points > 0 AND t.createdAt >= :since")
    long sumCreditsSince(LocalDateTime since);
}
