package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.service.FuelSaleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/fuel")
@CrossOrigin(origins = "*")
public class FuelSaleController {

    @Autowired
    private FuelSaleService fuelSaleService;

    // ATTENDANTS CAN SELL
    @PostMapping("/sell")
    @PreAuthorize("hasAnyAuthority('FUEL_ATTENDANT', 'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> recordSale(@RequestBody FuelSale sale) {
        try {
            FuelSale completedSale = fuelSaleService.processFuelSale(sale);
            return ResponseEntity.ok(completedSale);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // FIXED: Added FUEL_ATTENDANT so their POS Terminal can fetch the table data
    @GetMapping
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'EXECUTIVE_OWNER', 'ACCOUNTS_FINANCE_OFFICER', 'FUEL_ATTENDANT')")
    public ResponseEntity<List<FuelSale>> getAllSales() {
        return ResponseEntity.ok(fuelSaleService.getAllSales());
    }

    @DeleteMapping("/{saleId}")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> deleteSale(@PathVariable Long saleId, @RequestParam String reason) {
        try {
            fuelSaleService.deleteFuelSale(saleId, reason);
            return ResponseEntity.ok().body("Sale successfully voided.");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}