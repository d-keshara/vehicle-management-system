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

    // UPDATE: Modify existing part
    public SparePart updatePart(Long id, SparePart updatedPart) {
        return sparePartRepository.findById(id).map(part -> {
            part.setPartCode(updatedPart.getPartCode());
            part.setName(updatedPart.getName());
            part.setCategory(updatedPart.getCategory());
            part.setUnitPrice(updatedPart.getUnitPrice());
            part.setCurrentStock(updatedPart.getCurrentStock());
            part.setMinimumStockLevel(updatedPart.getMinimumStockLevel());
            return sparePartRepository.save(part);
        }).orElseThrow(() -> new RuntimeException("Part not found with ID: " + id));
    }

    // DELETE: Remove a part
    public void deletePart(Long id) {
        if (!sparePartRepository.existsById(id)) {
            throw new RuntimeException("Part not found with ID: " + id);
        }
        sparePartRepository.deleteById(id);
    }

    // DEDUCT: Deduct stock automatically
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