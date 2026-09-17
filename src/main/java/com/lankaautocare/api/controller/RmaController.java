package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.RmaRequest;
import com.lankaautocare.api.repository.RmaRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/rma")
@CrossOrigin(origins = "http://localhost:3000") // Securely locked to your Next.js port
public class RmaController {

    @Autowired
    private RmaRequestRepository rmaRepository;

    // 1. Fetch all RMA requests for the Supplier Dashboard
    @GetMapping
    public ResponseEntity<List<RmaRequest>> getAllRmas() {
        return ResponseEntity.ok(rmaRepository.findAll());
    }

    // 2. Log a new defective part (Will be used by the Inventory Manager later)
    @PostMapping("/add")
    public ResponseEntity<RmaRequest> createRma(@RequestBody RmaRequest request) {
        return ResponseEntity.ok(rmaRepository.save(request));
    }

    // 3. Process the RMA (Approve or Reject by the Supplier)
    @PutMapping("/{id}/process")
    public ResponseEntity<?> processRma(@PathVariable Long id, @RequestParam String status) {
        Optional<RmaRequest> rmaOpt = rmaRepository.findById(id);

        if (rmaOpt.isPresent()) {
            RmaRequest rma = rmaOpt.get();
            // Update the status and save
            rma.setStatus(status.toUpperCase());
            return ResponseEntity.ok(rmaRepository.save(rma));
        }
        return ResponseEntity.badRequest().body("RMA Record not found.");
    }
}