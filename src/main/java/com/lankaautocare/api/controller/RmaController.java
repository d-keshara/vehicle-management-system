package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.RmaRequest;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.repository.RmaRequestRepository;
import com.lankaautocare.api.repository.SparePartRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/rma")
@CrossOrigin(origins = "*")
public class RmaController {

    @Autowired
    private RmaRequestRepository rmaRepository;

    @Autowired
    private SparePartRepository sparePartRepository; // INJECTED FOR INVENTORY SYNC

    @GetMapping
    @PreAuthorize("hasAnyAuthority('SUPPLIER', 'INVENTORY_MANAGER', 'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<RmaRequest>> getAllRmas() {
        return ResponseEntity.ok(rmaRepository.findAll());
    }

    // 1. INITIATION: DEDUCT BROKEN STOCK IMMEDIATELY
    @PostMapping("/add")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> createRma(@RequestBody RmaRequest request) {
        Optional<SparePart> partOpt = sparePartRepository.findAll().stream()
                .filter(p -> p.getPartCode().equalsIgnoreCase(request.getPartCode()))
                .findFirst();

        if (partOpt.isPresent()) {
            SparePart part = partOpt.get();

            // Security check: Prevent returning phantom stock
            if (part.getCurrentStock() < request.getQuantity()) {
                return ResponseEntity.badRequest().body("Insufficient stock. Cannot return more parts than currently exist in the database.");
            }

            // Deduct the defective stock from the live catalog
            part.setCurrentStock(part.getCurrentStock() - request.getQuantity());
            sparePartRepository.save(part);

            return ResponseEntity.ok(rmaRepository.save(request));
        }
        return ResponseEntity.badRequest().body("Part not found in the master inventory.");
    }

    // 2. SUPPLIER ACTION: AUTHORIZE THE RETURN
    @PutMapping("/{id}/process")
    @PreAuthorize("hasAnyAuthority('SUPPLIER', 'SUPER_ADMIN')")
    public ResponseEntity<?> processRma(@PathVariable Long id, @RequestParam String status) {
        Optional<RmaRequest> rmaOpt = rmaRepository.findById(id);

        if (rmaOpt.isPresent()) {
            RmaRequest rma = rmaOpt.get();
            rma.setStatus(status.toUpperCase());
            return ResponseEntity.ok(rmaRepository.save(rma));
        }
        return ResponseEntity.badRequest().body("RMA Record not found.");
    }

    // 3. INVENTORY MANAGER ACTION: RECEIVE PHYSICAL REPLACEMENT
    @PutMapping("/{id}/receive-replacement")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> receiveReplacement(@PathVariable Long id) {
        Optional<RmaRequest> rmaOpt = rmaRepository.findById(id);

        if (rmaOpt.isPresent()) {
            RmaRequest rma = rmaOpt.get();
            if (!rma.getStatus().equals("APPROVED_REPLACEMENT")) {
                return ResponseEntity.badRequest().body("This RMA is not pending a replacement.");
            }

            rma.setStatus("REPLACEMENT_RECEIVED");
            rmaRepository.save(rma);

            // Inject the brand new replacement stock back into the catalog
            Optional<SparePart> partOpt = sparePartRepository.findAll().stream()
                    .filter(p -> p.getPartCode().equalsIgnoreCase(rma.getPartCode()))
                    .findFirst();

            if (partOpt.isPresent()) {
                SparePart part = partOpt.get();
                part.setCurrentStock(part.getCurrentStock() + rma.getQuantity());
                sparePartRepository.save(part);
            }

            return ResponseEntity.ok("Replacement received and stock injected successfully.");
        }
        return ResponseEntity.badRequest().body("RMA Record not found.");
    }

    // 4. FINANCE OFFICER ACTION: SETTLE REFUND
    @PutMapping("/{id}/settle")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> settleRmaFinancially(@PathVariable Long id) {
        Optional<RmaRequest> rmaOpt = rmaRepository.findById(id);

        if (rmaOpt.isPresent()) {
            RmaRequest rma = rmaOpt.get();
            if (!rma.getStatus().equals("APPROVED_REFUND")) {
                return ResponseEntity.badRequest().body("Only RMAs approved for refund can be financially settled.");
            }
            rma.setFinancialStatus("SETTLED");
            return ResponseEntity.ok(rmaRepository.save(rma));
        }
        return ResponseEntity.badRequest().body("RMA Record not found.");
    }
}