package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.repository.SparePartRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class SparePartService {

    @Autowired
    private SparePartRepository sparePartRepository;

    // CREATE: Add new part
    public SparePart addPart(SparePart part) {
        return sparePartRepository.save(part);
    }

    // READ: Get all parts
    public List<SparePart> getAllParts() {
        return sparePartRepository.findAll();
    }

    // SPRINT 2: Deduct stock automatically
    public void deductStock(Long partId, int quantityUsed) {
        SparePart part = sparePartRepository.findById(partId)
                .orElseThrow(() -> new RuntimeException("Part not found with ID: " + partId));

        if (part.getCurrentStock() < quantityUsed) {
            throw new RuntimeException("Insufficient stock for part: " + part.getName());
        }

        part.setCurrentStock(part.getCurrentStock() - quantityUsed);
        sparePartRepository.save(part);
    }
}