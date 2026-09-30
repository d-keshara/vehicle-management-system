package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.CustomerProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface CustomerProfileRepository extends JpaRepository<CustomerProfile, Long> {

    boolean existsByEmail(String email);

    Optional<CustomerProfile> findFirstByEmailIgnoreCase(String email);

    Optional<CustomerProfile> findFirstByUsername(String username);

    Optional<CustomerProfile> findFirstByVehicleRegNoIgnoreCase(String vehicleRegNo);
}
