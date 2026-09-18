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

    // 1. READ: Fetches all sales history for the frontend dashboard
    public List<FuelSale> getAllSales() {
        return fuelSaleRepository.findAll();
    }

    // 2. CREATE: Process sale and deduct inventory
    @Transactional
    public FuelSale processFuelSale(FuelSale sale) {
        FuelTank tank = fuelTankRepository.findByFuelType(sale.getFuelType())
                .orElseThrow(() -> new RuntimeException("Error: Master tank not found for " + sale.getFuelType()));

        if (tank.getCurrentStock() < sale.getLitersPumped()) {
            throw new RuntimeException("Pump Error: Insufficient stock. Only " + tank.getCurrentStock() + "L remaining.");
        }

        tank.setCurrentStock(tank.getCurrentStock() - sale.getLitersPumped());
        fuelTankRepository.save(tank);

        sale.setSaleDate(LocalDateTime.now());
        return fuelSaleRepository.save(sale);
    }
    // 3. DELETE: Remove sale and restore inventory
    @Transactional
    public void deleteFuelSale(Long saleId) {
        FuelSale sale = fuelSaleRepository.findById(saleId)
                .orElseThrow(() -> new RuntimeException("Error: Sale record not found."));

        FuelTank tank = fuelTankRepository.findByFuelType(sale.getFuelType())
                .orElseThrow(() -> new RuntimeException("Error: Master tank not found for " + sale.getFuelType()));

        // Reverse the stock deduction
        tank.setCurrentStock(tank.getCurrentStock() + sale.getLitersPumped());
        fuelTankRepository.save(tank);

        // Delete the transaction record
        fuelSaleRepository.delete(sale);
    }
}