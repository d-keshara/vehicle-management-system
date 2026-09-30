package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FuelDelivery;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface FuelDeliveryRepository extends JpaRepository<FuelDelivery, Long> {
    List<FuelDelivery> findBySupplierId(Long supplierId);

    List<FuelDelivery> findBySupplierIdIsNull();

    // Orders not yet received — their liters are already spoken for in the tank.
    List<FuelDelivery> findByFuelTypeAndStatusIn(String fuelType, Collection<String> statuses);
}
