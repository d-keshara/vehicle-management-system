package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.RmaRequest;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.StockMovement;
import com.lankaautocare.api.entity.Supplier;
import com.lankaautocare.api.repository.RmaRequestRepository;
import com.lankaautocare.api.service.AuditLogService;
import com.lankaautocare.api.service.RmaService;
import com.lankaautocare.api.service.SparePartService;
import com.lankaautocare.api.service.SupplierService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;
import java.util.Set;

// CORS is handled globally by SecurityConfig's CorsConfigurationSource.
@RestController
@RequestMapping("/api/rma")
public class RmaController {

    // The only decisions a supplier can make on a PENDING return.
    private static final Set<String> SUPPLIER_DECISIONS = Set.of("APPROVED_REPLACEMENT", "APPROVED_REFUND", "REJECTED");

    public record CreateRmaRequest(String partCode, Integer quantity, String reason, Long supplierId) {}

    @Autowired
    private SupplierService supplierService;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private RmaRequestRepository rmaRepository;

    @Autowired
    private RmaService rmaService;

    @Autowired
    private SparePartService sparePartService; // all stock changes go through the movement ledger

    @GetMapping
    @PreAuthorize("hasAnyAuthority('SUPPLIER', 'INVENTORY_MANAGER', 'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> getAllRmas() {
        // Suppliers only ever receive their own company's returns. This used
        // to send every supplier's returns to the browser and hide the rest there.
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (SupplierService.isSupplier(auth)) {
            try {
                return ResponseEntity.ok(rmaRepository.findBySupplierId(supplierService.currentSupplier().getId()));
            } catch (RuntimeException e) {
                return ResponseEntity.badRequest().body(e.getMessage());
            }
        }
        return ResponseEntity.ok(rmaRepository.findAll());
    }

    // 1. INITIATION: DEDUCT BROKEN STOCK IMMEDIATELY
    @Transactional
    @PostMapping("/add")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> createRma(@RequestBody CreateRmaRequest request) {
        if (request.quantity() == null || request.quantity() <= 0)
            return ResponseEntity.badRequest().body("Quantity must be greater than zero.");
        if (request.reason() == null || request.reason().trim().length() < 5)
            return ResponseEntity.badRequest().body("Describe the defect (at least 5 characters).");
        if (request.reason().trim().length() > 300)
            return ResponseEntity.badRequest().body("Keep the defect description under 300 characters.");

        Supplier supplier;
        try {
            // Returns go back to a parts supplier; a suspended supplier still
            // owes us for faulty goods, so only the category is checked.
            supplier = supplierService.require(request.supplierId());
            if (!supplier.supplies(Supplier.SPARE_PARTS))
                return ResponseEntity.badRequest().body(supplier.getCompanyName() + " isn't a spare-parts supplier.");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }

        Optional<SparePart> partOpt = sparePartService.findByCode(request.partCode());
        if (partOpt.isEmpty()) return ResponseEntity.badRequest().body("Part not found in the master inventory.");
        SparePart part = partOpt.get();

        // Security check: Prevent returning phantom stock
        if (part.getCurrentStock() < request.quantity()) {
            return ResponseEntity.badRequest().body("Insufficient stock. Cannot return more parts than currently exist in the database.");
        }

        RmaRequest saved = rmaService.raise(part, request.quantity(), request.reason().trim(), supplier);

        // Deduct the defective stock from the live catalog (recorded against the RMA).
        sparePartService.deductStock(part.getPartID(), request.quantity(), StockMovement.RMA_OUT, RmaService.reference(saved.getId()));
        return ResponseEntity.ok(saved);
    }

    // 2. SUPPLIER ACTION: AUTHORIZE THE RETURN
    @Transactional
    @PutMapping("/{id}/process")
    @PreAuthorize("hasAnyAuthority('SUPPLIER', 'SUPER_ADMIN')")
    public ResponseEntity<?> processRma(@PathVariable Long id, @RequestParam String status) {
        Optional<RmaRequest> rmaOpt = rmaRepository.findByIdForUpdate(id);
        if (rmaOpt.isEmpty()) return ResponseEntity.badRequest().body("RMA Record not found.");
        RmaRequest rma = rmaOpt.get();

        // Previously any supplier could set any status on any return.
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (SupplierService.isSupplier(auth)) {
            try {
                supplierService.assertOwnedByCurrentSupplier(rma.getSupplierId());
            } catch (SecurityException e) {
                return ResponseEntity.status(403).body(e.getMessage());
            } catch (RuntimeException e) {
                return ResponseEntity.badRequest().body(e.getMessage());
            }
        }

        String decision = status == null ? "" : status.trim().toUpperCase();
        if (!SUPPLIER_DECISIONS.contains(decision))
            return ResponseEntity.badRequest().body("Decision must be APPROVED_REPLACEMENT, APPROVED_REFUND or REJECTED.");
        if (!"PENDING".equals(rma.getStatus()))
            return ResponseEntity.badRequest().body("This return has already been decided (" + rma.getStatus() + ").");

        rma.setStatus(decision);
        RmaRequest saved = rmaRepository.save(rma);
        auditLogService.logAction("RMA_" + decision, String.format("%s set RMA-%04d (%s x%d, Rs.%.2f) to %s.",
                auth.getName(), rma.getId(), rma.getPartName(), rma.getQuantity(), rma.getTotalValue(), decision));
        return ResponseEntity.ok(saved);
    }

    // 3. INVENTORY MANAGER ACTION: RECEIVE PHYSICAL REPLACEMENT
    @Transactional
    @PutMapping("/{id}/receive-replacement")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> receiveReplacement(@PathVariable Long id) {
        // Locked so a double click can't add the replacement stock twice.
        Optional<RmaRequest> rmaOpt = rmaRepository.findByIdForUpdate(id);

        if (rmaOpt.isPresent()) {
            RmaRequest rma = rmaOpt.get();
            if (!rma.getStatus().equals("APPROVED_REPLACEMENT")) {
                return ResponseEntity.badRequest().body("This RMA is not pending a replacement.");
            }

            rma.setStatus("REPLACEMENT_RECEIVED");
            rmaRepository.save(rma);

            // Inject the brand new replacement stock back into the catalog (recorded against the RMA).
            sparePartService.receiveReplacement(rma.getPartCode(), rma.getQuantity(), String.format("RMA-%04d", rma.getId()));

            return ResponseEntity.ok("Replacement received and stock injected successfully.");
        }
        return ResponseEntity.badRequest().body("RMA Record not found.");
    }

    // 4. FINANCE OFFICER ACTION: SETTLE REFUND
    @Transactional
    @PutMapping("/{id}/settle")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> settleRmaFinancially(@PathVariable Long id) {
        Optional<RmaRequest> rmaOpt = rmaRepository.findByIdForUpdate(id);

        if (rmaOpt.isPresent()) {
            RmaRequest rma = rmaOpt.get();
            if (!rma.getStatus().equals("APPROVED_REFUND")) {
                return ResponseEntity.badRequest().body("Only RMAs approved for refund can be financially settled.");
            }
            if ("SETTLED".equals(rma.getFinancialStatus())) {
                return ResponseEntity.badRequest().body("This refund has already been settled.");
            }
            rma.setFinancialStatus("SETTLED");
            rma.setSettledAt(java.time.LocalDateTime.now());
            return ResponseEntity.ok(rmaRepository.save(rma));
        }
        return ResponseEntity.badRequest().body("RMA Record not found.");
    }
}