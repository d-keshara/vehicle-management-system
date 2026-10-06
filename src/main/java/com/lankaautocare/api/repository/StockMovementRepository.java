package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.StockMovement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    List<StockMovement> findByPartIdOrderByCreatedAtDesc(Long partId);

    List<StockMovement> findTop100ByOrderByCreatedAtDesc();

    List<StockMovement> findByCreatedAtAfter(LocalDateTime since);

    List<StockMovement> findByType(String type);

    boolean existsByPartIdAndTypeNot(Long partId, String type);
}
