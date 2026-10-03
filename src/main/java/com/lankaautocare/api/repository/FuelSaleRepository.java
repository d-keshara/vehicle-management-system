package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.FuelSale;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface FuelSaleRepository extends JpaRepository<FuelSale, Long> {
    List<FuelSale> findBySaleDateBetween(LocalDateTime start, LocalDateTime end);

    Page<FuelSale> findByAttendantName(String attendantName, Pageable pageable);

    List<FuelSale> findTop50ByVehicleRegNoIgnoreCaseOrderBySaleIdDesc(String vehicleRegNo);

    // Litres sold against one fuel pass since a point in time (voided sales don't count).
    @Query("SELECT COALESCE(SUM(s.litersPumped), 0) FROM FuelSale s " +
           "WHERE s.fuelPassId = :passId AND s.saleDate >= :since " +
           "AND (s.status IS NULL OR s.status <> 'VOIDED')")
    Double sumLitersForPassSince(@Param("passId") Long passId, @Param("since") LocalDateTime since);

    // Non-voided sales belonging to one shift. Sales recorded before shiftId
    // existed are matched the old way (same attendant, on/after shift start)
    // so shifts that were already open during the upgrade still reconcile.
    @Query("SELECT s FROM FuelSale s " +
           "WHERE (s.status IS NULL OR s.status <> 'VOIDED') " +
           "AND (s.shiftId = :shiftId " +
           "     OR (s.shiftId IS NULL AND s.attendantName = :attendant AND s.saleDate >= :shiftStart))")
    List<FuelSale> findCountableSalesForShift(@Param("shiftId") Long shiftId,
                                              @Param("attendant") String attendant,
                                              @Param("shiftStart") LocalDateTime shiftStart);

    // Liters sold (excluding voids) of one fuel since a point in time — the
    // throughput a tank dip variance is measured against.
    @Query("SELECT COALESCE(SUM(s.litersPumped), 0) FROM FuelSale s " +
           "WHERE s.fuelType = :fuelType AND s.saleDate >= :since " +
           "AND (s.status IS NULL OR s.status <> 'VOIDED')")
    Double sumLitersSoldSince(@Param("fuelType") String fuelType, @Param("since") LocalDateTime since);
}
