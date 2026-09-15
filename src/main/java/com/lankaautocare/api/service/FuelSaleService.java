package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.FuelTankRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class FuelSaleService {

    @Autowired
    private FuelSaleRepository fuelSaleRepository;

    @Autowired
    private FuelTankRepository fuelTankRepository;

    @Transactional
    public FuelSale processFuelSale(FuelSale sale) {
        // 1. Locate the master tank for the requested fuel type
        FuelTank tank = fuelTankRepository.findByFuelType(sale.getFuelType())
                .orElseThrow(() -> new RuntimeException("Error: Master tank not found for " + sale.getFuelType()));

        // 2. Validate sufficient stock
        if (tank.getCurrentStock() < sale.getLitersPumped()) {
            throw new RuntimeException("Pump Error: Insufficient stock. Only " + tank.getCurrentStock() + "L remaining.");
        }

        // 3. Deduct the pumped liters
        tank.setCurrentStock(tank.getCurrentStock() - sale.getLitersPumped());
        fuelTankRepository.save(tank);

        // 4. Timestamp and save the official transaction
        sale.setSaleDate(LocalDateTime.now());
        return fuelSaleRepository.save(sale);
    }

    // Fetch all fuel transactions
    public List<FuelSale> getAllSales() {
        return fuelSaleRepository.findAll();
    }
}