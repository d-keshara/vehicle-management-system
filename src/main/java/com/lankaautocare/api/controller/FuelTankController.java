package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.repository.FuelTankRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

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
}