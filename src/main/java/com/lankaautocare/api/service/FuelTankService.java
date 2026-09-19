package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.repository.FuelTankRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class FuelTankService {

    @Autowired
    private FuelTankRepository fuelTankRepository;

    // READ: Fetch all tanks for live monitoring
    public List<FuelTank> getAllTanks() {
        return fuelTankRepository.findAll();
    }

    // UPDATE: Process a fuel delivery
    public FuelTank refillTank(Long tankId, Double deliveryAmount) {
        FuelTank tank = fuelTankRepository.findById(tankId)
                .orElseThrow(() -> new RuntimeException("Tank not found in the database."));

        // Enterprise Validation: Prevent overfilling
        if (tank.getCurrentStock() + deliveryAmount > tank.getCapacity()) {
            throw new RuntimeException("Delivery rejected: Amount exceeds maximum safe capacity of the tank.");
        }

        tank.setCurrentStock(tank.getCurrentStock() + deliveryAmount);
        return fuelTankRepository.save(tank);
    }
}