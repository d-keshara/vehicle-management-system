package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FuelTank;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface FuelTankRepository extends JpaRepository<FuelTank, Long> {

    Optional<FuelTank> findByFuelType(String fuelType);

    // NEW: Strict Concurrency Lock to prevent race-condition overdrafts
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM FuelTank f WHERE f.fuelType = :fuelType")
    Optional<FuelTank> findByFuelTypeForUpdate(@Param("fuelType") String fuelType);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM FuelTank f WHERE f.tankId = :tankId")
    Optional<FuelTank> findByIdForUpdate(@Param("tankId") Long tankId);
}