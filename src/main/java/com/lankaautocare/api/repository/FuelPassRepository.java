package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FuelPass;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface FuelPassRepository extends JpaRepository<FuelPass, Long> {

    Optional<FuelPass> findByCode(String code);

    // Holds the pass row for the rest of the sale, so two pumps selling to the same
    // vehicle at once can't both pass the quota check.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM FuelPass p WHERE p.passId = :passId")
    Optional<FuelPass> lockById(@Param("passId") Long passId);

    Optional<FuelPass> findByVehicleRegNoIgnoreCase(String vehicleRegNo);

    List<FuelPass> findByCustomerUsernameOrderByPassIdAsc(String customerUsername);

    List<FuelPass> findAllByOrderByPassIdDesc();
}
