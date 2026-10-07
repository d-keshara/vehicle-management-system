package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.CustomerProfile;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface CustomerProfileRepository extends JpaRepository<CustomerProfile, Long> {

    boolean existsByEmail(String email);

    Optional<CustomerProfile> findFirstByEmailIgnoreCase(String email);

    Optional<CustomerProfile> findFirstByUsername(String username);

    Optional<CustomerProfile> findFirstByVehicleRegNoIgnoreCase(String vehicleRegNo);

    // Row lock for points changes: two bills paid with points at the same moment
    // would otherwise both see the same balance and spend it twice.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM CustomerProfile p WHERE p.customerID = :id")
    Optional<CustomerProfile> findByIdForUpdate(@Param("id") Long id);
}
