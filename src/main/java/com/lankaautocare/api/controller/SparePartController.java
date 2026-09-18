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

    @GetMapping
    public ResponseEntity<List<SparePart>> getAllParts() {
        return ResponseEntity.ok(sparePartService.getAllParts());
    }

    @PostMapping
    public ResponseEntity<SparePart> addPart(@RequestBody SparePart part) {
        return ResponseEntity.ok(sparePartService.addPart(part));
    }

    // NEW: Handle Edit requests from the frontend
    @PutMapping("/{id}")
    public ResponseEntity<?> updatePart(@PathVariable Long id, @RequestBody SparePart part) {
        try {
            return ResponseEntity.ok(sparePartService.updatePart(id, part));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // NEW: Handle Delete requests from the frontend
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deletePart(@PathVariable Long id) {
        try {
            sparePartService.deletePart(id);
            return ResponseEntity.ok().body("Part deleted successfully");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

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