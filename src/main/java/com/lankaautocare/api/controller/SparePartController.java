package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.service.SparePartService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/parts")
@CrossOrigin(origins = "*")
public class SparePartController {

    @Autowired
    private SparePartService sparePartService;

    // 1. READ: Fetch all parts for the inventory dashboard
    @GetMapping
    public ResponseEntity<List<SparePart>> getAllParts() {
        return ResponseEntity.ok(sparePartService.getAllParts());
    }

    // 2. CREATE: Add a new spare part to the inventory
    @PostMapping
    public ResponseEntity<SparePart> addPart(@RequestBody SparePart part) {
        return ResponseEntity.ok(sparePartService.addPart(part));
    }

    // 3. UPDATE: Deduct stock when a part is used in a service
    @PutMapping("/{partId}/deduct")
    public ResponseEntity<?> deductStock(@PathVariable Long partId, @RequestParam int quantity) {
        try {
            sparePartService.deductStock(partId, quantity);
            return ResponseEntity.ok().body("Stock deducted successfully");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}