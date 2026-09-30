package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.RmaRequest;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.Supplier;
import com.lankaautocare.api.repository.RmaRequestRepository;
import com.lankaautocare.api.repository.SparePartRepository;
import com.lankaautocare.api.service.AuditLogService;
import com.lankaautocare.api.service.SupplierService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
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
    private SparePartRepository sparePartRepository; // INJECTED FOR INVENTORY SYNC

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
        if (request.reason() == null || request.reason().isBlank())
            return ResponseEntity.badRequest().body("Describe the defect.");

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

        Optional<SparePart> partOpt = sparePartRepository.findAll().stream()
                .filter(p -> p.getPartCode().equalsIgnoreCase(request.partCode()))
                .findFirst();
        if (partOpt.isEmpty()) return ResponseEntity.badRequest().body("Part not found in the master inventory.");
        SparePart part = partOpt.get();

        // Security check: Prevent returning phantom stock
        if (part.getCurrentStock() < request.quantity()) {
            return ResponseEntity.badRequest().body("Insufficient stock. Cannot return more parts than currently exist in the database.");
        }

        // Deduct the defective stock from the live catalog
        part.setCurrentStock(part.getCurrentStock() - request.quantity());
        sparePartRepository.save(part);

        // Credit value is what we PAID for the parts (cost price), which is
        // what the supplier refunds — not our retail selling price. Falls
        // back to retail only for parts with no recorded cost.
        BigDecimal perUnit = part.getCostPrice() != null && part.getCostPrice().signum() > 0 ? part.getCostPrice() : part.getUnitPrice();

        RmaRequest rma = new RmaRequest();
        rma.setPartCode(part.getPartCode());
        rma.setPartName(part.getName());
        rma.setQuantity(request.quantity());
        rma.setReason(request.reason().trim());
        rma.setSupplierId(supplier.getId());
        rma.setSupplierName(supplier.getCompanyName());
        rma.setTotalValue(perUnit == null ? 0.0 : perUnit.multiply(BigDecimal.valueOf(request.quantity())).doubleValue());
        return ResponseEntity.ok(rmaRepository.save(rma));
    }

    // 2. SUPPLIER ACTION: AUTHORIZE THE RETURN
    @PutMapping("/{id}/process")
    @PreAuthorize("hasAnyAuthority('SUPPLIER', 'SUPER_ADMIN')")
    public ResponseEntity<?> processRma(@PathVariable Long id, @RequestParam String status) {
        Optional<RmaRequest> rmaOpt = rmaRepository.findById(id);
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