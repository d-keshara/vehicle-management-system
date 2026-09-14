package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.service.FuelSaleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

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
            // Returns a 400 Bad Request if stock is too low or tank is missing
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}