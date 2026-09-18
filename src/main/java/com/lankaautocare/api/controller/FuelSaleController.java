package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.service.FuelSaleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/fuel")
@CrossOrigin(origins = "*")
public class FuelSaleController {

    @Autowired
    private FuelSaleService fuelSaleService;

    @PostMapping("/sell")
    public ResponseEntity<?> recordSale(@RequestBody FuelSale sale) {
        try {
            FuelSale completedSale = fuelSaleService.processFuelSale(sale);
            return ResponseEntity.ok(completedSale);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping
    public ResponseEntity<List<FuelSale>> getAllSales() {
        return ResponseEntity.ok(fuelSaleService.getAllSales());
    }
    @DeleteMapping("/{saleId}")
    public ResponseEntity<?> deleteSale(@PathVariable Long saleId) {
        try {
            fuelSaleService.deleteFuelSale(saleId);
            return ResponseEntity.ok().body("Sale successfully voided and tank stock restored.");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}