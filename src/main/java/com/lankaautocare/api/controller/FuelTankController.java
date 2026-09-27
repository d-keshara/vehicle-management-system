package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.service.FuelTankService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tanks")
@CrossOrigin(origins = "*")
public class FuelTankController {

    @Autowired
    private FuelTankService fuelTankService;

    // Handles the live sync polling from the dashboard - ATTENDANTS CAN VIEW
    @GetMapping
    @PreAuthorize("hasAnyAuthority('FUEL_ATTENDANT', 'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<FuelTank>> getAllTanks() {
        return ResponseEntity.ok(fuelTankService.getAllTanks());
    }

    // ONLY SUPERVISORS CAN LOG A PHYSICAL REFILL
    @PostMapping("/refill")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> refillTank(@RequestBody Map<String, Object> payload) {
        try {
            Long tankId = Long.valueOf(payload.get("tankId").toString());
            Double deliveryAmount = Double.valueOf(payload.get("deliveryAmount").toString());

            FuelTank updatedTank = fuelTankService.refillTank(tankId, deliveryAmount);
            return ResponseEntity.ok(updatedTank);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}