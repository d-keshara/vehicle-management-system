package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FuelDelivery;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface FuelDeliveryRepository extends JpaRepository<FuelDelivery, Long> {
    List<FuelDelivery> findBySupplierId(Long supplierId);

    List<FuelDelivery> findBySupplierIdIsNull();

    // Orders not yet received — their liters are already spoken for in the tank.
    List<FuelDelivery> findByFuelTypeAndStatusIn(String fuelType, Collection<String> statuses);

    // Row lock for dispatch / receive / cancel: a second click waits and then sees the
    // new status, instead of filling the tank (and billing Finance) twice.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM FuelDelivery d WHERE d.id = :id")
    java.util.Optional<FuelDelivery> findByIdForUpdate(@Param("id") Long id);

    // A bill raised by receiving a delivery (see FuelDeliveryController.receiveDelivery).
    boolean existsByPayableId(Long payableId);
}
