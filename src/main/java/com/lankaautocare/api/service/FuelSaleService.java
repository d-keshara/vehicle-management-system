package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.FuelTank;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.FuelTankRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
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

    @Autowired
    private AuditLogService auditLogService;

    public List<FuelSale> getAllSales() {
        return fuelSaleRepository.findAll();
    }

    @Transactional
    public FuelSale processFuelSale(FuelSale sale) {
        // 1. Fetch and LOCK the tank to prevent simultaneous overdrafts
        FuelTank tank = fuelTankRepository.findByFuelTypeForUpdate(sale.getFuelType())
                .orElseThrow(() -> new RuntimeException("Error: Master tank not found for " + sale.getFuelType()));

        if (tank.getCurrentStock() < sale.getLitersPumped()) {
            throw new RuntimeException("Pump Error: Insufficient stock. Only " + tank.getCurrentStock() + "L remaining.");
        }

        // 2. SECURE PRICING: Backend calculates the cost natively, ignoring frontend manipulation
        if (tank.getPricePerLiter() <= 0) {
            throw new RuntimeException("Pricing Error: Fuel price is not configured for " + tank.getFuelType());
        }

        double secureTotalCost = sale.getLitersPumped() * tank.getPricePerLiter();
        sale.setTotalCost(secureTotalCost);

        // 3. Deduct inventory safely
        tank.setCurrentStock(tank.getCurrentStock() - sale.getLitersPumped());
        fuelTankRepository.save(tank);

        // 4. Stamp Security Identity
        org.springframework.security.core.Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String currentUsername = (auth != null && auth.getName() != null) ? auth.getName() : "Unknown Attendant";

        sale.setAttendantName(currentUsername);
        sale.setSaleDate(LocalDateTime.now());

        FuelSale savedSale = fuelSaleRepository.save(sale);

        auditLogService.logAction("FUEL_SALE", "Attendant " + currentUsername + " sold " + sale.getLitersPumped() + "L of " + sale.getFuelType() + " at Pump " + sale.getPumpNumber() + " for Rs." + secureTotalCost);

        return savedSale;
    }

    @Transactional
    public void deleteFuelSale(Long saleId, String voidReason) {
        FuelSale sale = fuelSaleRepository.findById(saleId)
                .orElseThrow(() -> new RuntimeException("Error: Sale record not found."));

        // Use standard fetch here since we are just adding stock back
        FuelTank tank = fuelTankRepository.findByFuelType(sale.getFuelType())
                .orElseThrow(() -> new RuntimeException("Error: Master tank not found for " + sale.getFuelType()));

        tank.setCurrentStock(tank.getCurrentStock() + sale.getLitersPumped());
        fuelTankRepository.save(tank);

        fuelSaleRepository.delete(sale);

        org.springframework.security.core.Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String currentUsername = (auth != null && auth.getName() != null) ? auth.getName() : "System";

        // NEW: Enforce void reasoning in the master audit log
        auditLogService.logAction("FUEL_SALE_VOIDED", "Supervisor " + currentUsername + " voided sale #" + saleId + ". Reason: " + voidReason + ". " + sale.getLitersPumped() + "L restored.");
    }
}