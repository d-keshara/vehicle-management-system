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

    // 1. CREATE: Add new spare part
    @PostMapping
    public ResponseEntity<SparePart> addSparePart(@RequestBody SparePart sparePart) {
        SparePart savedPart = sparePartService.addSparePart(sparePart);
        return ResponseEntity.ok(savedPart);
    }

    // 2. READ: Get all spare parts
    @GetMapping
    public ResponseEntity<List<SparePart>> getAllSpareParts() {
        return ResponseEntity.ok(sparePartService.getAllSpareParts());
    }
}