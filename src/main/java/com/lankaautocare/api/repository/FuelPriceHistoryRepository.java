package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FuelPriceHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface FuelPriceHistoryRepository extends JpaRepository<FuelPriceHistory, Long> {
    List<FuelPriceHistory> findTop100ByOrderByIdDesc();
}
