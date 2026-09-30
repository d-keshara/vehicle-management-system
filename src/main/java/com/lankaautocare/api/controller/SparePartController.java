package com.lankaautocare.api.controller;

import com.lankaautocare.api.config.ApiExceptionHandler;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.service.SparePartService;
import com.lankaautocare.api.service.SupplierService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Supplier;

// Stock only changes through SparePartService (jobs, POS, purchase orders, RMA,
// or an explicit adjustment with a reason) — the old raw PUT /{id}/deduct that
// bypassed all of that has been removed.
@RestController
@RequestMapping("/api/parts")
public class SparePartController {

    private static final String MANAGERS = "'INVENTORY_MANAGER', 'SUPER_ADMIN'";
    private static final String READERS = MANAGERS + ", 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER', 'ACCOUNTS_FINANCE_OFFICER'";

    @Autowired
    private SparePartService sparePartService;

    @Autowired
    private SupplierService supplierService;

    public record RegisterWithInvoiceRequest(SparePart part, Long supplierId, Double costPerUnit) {}
    public record AdjustRequest(Integer countedQuantity, String reason) {}

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (RuntimeException e) {
            return ApiExceptionHandler.toResponse(e);
        }
    }

    @GetMapping
    public ResponseEntity<List<SparePart>> getAllParts() {
        return ResponseEntity.ok(sparePartService.getAllParts());
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> addPart(@RequestBody SparePart part) {
        return run(() -> sparePartService.addPart(part));
    }

    // Registering a brand-new part with its first batch of stock records what
    // that stock cost and raises the supplier invoice for Finance.
    @PostMapping("/register-with-invoice")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> registerWithInvoice(@RequestBody RegisterWithInvoiceRequest request) {
        if (request.part() == null) return ResponseEntity.badRequest().body("Part details are required.");
        if (request.supplierId() == null)
            return ResponseEntity.badRequest().body("Supplier is required to record an initial purchase.");
        if (request.costPerUnit() == null || request.costPerUnit() <= 0)
            return ResponseEntity.badRequest().body("Cost per unit must be greater than zero.");
        if (request.part().getCurrentStock() == null || request.part().getCurrentStock() <= 0)
            return ResponseEntity.badRequest().body("Initial stock must be greater than zero to record a purchase invoice.");

        return run(() -> {
            com.lankaautocare.api.entity.Supplier supplier = supplierService.requireOrderable(request.supplierId(), com.lankaautocare.api.entity.Supplier.SPARE_PARTS);
            SparePart part = request.part();
            part.setCostPrice(BigDecimal.valueOf(request.costPerUnit()));
            double totalBatchCost = request.costPerUnit() * part.getCurrentStock();
            return sparePartService.processSupplierDelivery(part, supplier, totalBatchCost, supplierService.dueDateFor(supplier));
        });
    }

    // Details only; stock is changed with /adjust.
    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> updatePart(@PathVariable Long id, @RequestBody SparePart part) {
        return run(() -> sparePartService.updatePart(id, part));
    }

    // Physical stock count correction, with a reason.
    @PutMapping("/{id}/adjust")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> adjustStock(@PathVariable Long id, @RequestBody AdjustRequest request) {
        return run(() -> sparePartService.adjustStock(id, request.countedQuantity(), request.reason()));
    }

    // Discontinue / reactivate (parts with history can't be deleted).
    @PutMapping("/{id}/active")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> setActive(@PathVariable Long id, @RequestParam boolean value) {
        return run(() -> sparePartService.setActive(id, value));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> deletePart(@PathVariable Long id) {
        return run(() -> {
            sparePartService.deletePart(id);
            return "Part deleted successfully";
        });
    }

    // --- Stock ledger, low stock and reporting ---

    @GetMapping("/{id}/movements")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> movements(@PathVariable Long id) {
        return run(() -> sparePartService.movementsFor(id));
    }

    @GetMapping("/movements")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> recentMovements() {
        return run(sparePartService::recentMovements);
    }

    @GetMapping("/low-stock")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> lowStock() {
        return run(sparePartService::lowStock);
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> summary() {
        return run(sparePartService::summary);
    }
}
