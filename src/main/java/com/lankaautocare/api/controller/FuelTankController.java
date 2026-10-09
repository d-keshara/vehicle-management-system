package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.FuelPriceHistory;
import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.entity.TankDipReading;
import com.lankaautocare.api.service.FuelTankService;
import com.lankaautocare.api.util.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

// CORS is handled globally by SecurityConfig's CorsConfigurationSource.
@RestController
@RequestMapping("/api/tanks")
public class FuelTankController {

    @Autowired
    private FuelTankService fuelTankService;

    public record PriceUpdateRequest(Double pricePerLiter) {}
    public record CreateTankRequest(String fuelType, Double capacity) {}
    public record ReorderLevelRequest(Double reorderLevel) {}
    public record DipRequest(Double measuredStock, Boolean adjustBookStock, String note) {}


    @GetMapping
    @PreAuthorize("hasAnyAuthority('FUEL_ATTENDANT', 'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'EXECUTIVE_OWNER', 'ACCOUNTS_FINANCE_OFFICER')")
    public ResponseEntity<List<FuelTank>> getAllTanks() {
        return ResponseEntity.ok(fuelTankService.getAllTanks());
    }

    // Recent dip readings across all tanks, newest first.
    @GetMapping("/dips")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'EXECUTIVE_OWNER', 'ACCOUNTS_FINANCE_OFFICER')")
    public ResponseEntity<List<TankDipReading>> getRecentDips() {
        return ResponseEntity.ok(fuelTankService.getRecentDips());
    }

    // Every pump price change, newest first.
    @GetMapping("/price-history")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'EXECUTIVE_OWNER', 'ACCOUNTS_FINANCE_OFFICER')")
    public ResponseEntity<List<FuelPriceHistory>> getPriceHistory() {
        return ResponseEntity.ok(fuelTankService.getPriceHistory());
    }

    @PostMapping("/{tankId}/dips")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> recordDip(@PathVariable Long tankId, @RequestBody DipRequest request) {
        try {
            return ResponseEntity.ok(fuelTankService.recordDip(
                    tankId, request.measuredStock(), Boolean.TRUE.equals(request.adjustBookStock()), request.note()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PutMapping("/{tankId}/reorder-level")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> updateReorderLevel(@PathVariable Long tankId, @RequestBody ReorderLevelRequest request) {
        try {
            return ResponseEntity.ok(fuelTankService.updateReorderLevel(tankId, request.reorderLevel()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> createTank(@RequestBody CreateTankRequest request) {
        try {
            FuelTank createdTank = fuelTankService.createTank(request.fuelType(), request.capacity());
            return ResponseEntity.ok(createdTank);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PutMapping("/{tankId}/price")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> updatePrice(@PathVariable Long tankId, @RequestBody PriceUpdateRequest request) {
        if (request.pricePerLiter() == null) return ResponseEntity.badRequest().body("Enter a price before saving.");
        try {
            FuelTank updatedTank = fuelTankService.updatePrice(tankId, Money.of(request.pricePerLiter()));
            return ResponseEntity.ok(updatedTank);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}
