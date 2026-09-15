package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FuelTank;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;

@Repository
public interface FuelTankRepository extends JpaRepository<FuelTank, Long> {
    Optional<FuelTank> findByFuelType(String fuelType);
}