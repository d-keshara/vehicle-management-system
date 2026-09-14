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

    // Add a new spare part to inventory
    public SparePart addSparePart(SparePart sparePart) {
        return sparePartRepository.save(sparePart);
    }

    // Fetch all spare parts
    public List<SparePart> getAllSpareParts() {
        return sparePartRepository.findAll();
    }
}