package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FuelPass;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface FuelPassRepository extends JpaRepository<FuelPass, Long> {

    Optional<FuelPass> findByCode(String code);

    Optional<FuelPass> findByVehicleRegNoIgnoreCase(String vehicleRegNo);

    List<FuelPass> findByCustomerUsernameOrderByPassIdAsc(String customerUsername);

    List<FuelPass> findAllByOrderByPassIdDesc();
}
