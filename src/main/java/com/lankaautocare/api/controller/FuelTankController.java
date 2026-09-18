package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.repository.FuelTankRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/tanks")
@CrossOrigin(origins = "*")
public class FuelTankController {

    @Autowired
    private FuelTankRepository fuelTankRepository;

    // READ: Get all master fuel tanks and their current stock
    @GetMapping
    public ResponseEntity<List<FuelTank>> getAllTanks() {
        return ResponseEntity.ok(fuelTankRepository.findAll());
    }

    // UPDATE: Add received fuel volume to the master tank
    @PutMapping("/refill/{tankId}")
    public ResponseEntity<?> refillTank(@PathVariable Long tankId, @RequestParam Double receivedVolume) {
        Optional<FuelTank> tankOpt = fuelTankRepository.findById(tankId);

        if (tankOpt.isPresent()) {
            FuelTank tank = tankOpt.get();

            // Prevent overflowing the tank capacity
            if (tank.getCurrentStock() + receivedVolume > tank.getCapacity()) {
                return ResponseEntity.badRequest().body("Error: Refill volume exceeds maximum tank capacity.");
            }

            tank.setCurrentStock(tank.getCurrentStock() + receivedVolume);
            return ResponseEntity.ok(fuelTankRepository.save(tank));
        }

        return ResponseEntity.badRequest().body("Error: Tank not found.");
    }
}