package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.ShiftHandover;
import com.lankaautocare.api.repository.ShiftHandoverRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.List;

@Service
public class ShiftHandoverService {

    @Autowired
    private ShiftHandoverRepository shiftHandoverRepository;

    public List getAllHandovers() {
        return shiftHandoverRepository.findAll();
    }

    public ShiftHandover approveHandover(Long id) {
        ShiftHandover handover = shiftHandoverRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Handover not found with ID: " + id));
        handover.setStatus("APPROVED");
        return shiftHandoverRepository.save(handover);
    }
}