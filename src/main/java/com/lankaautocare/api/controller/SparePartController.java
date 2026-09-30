package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.Supplier;
import com.lankaautocare.api.service.SparePartService;
import com.lankaautocare.api.service.SupplierService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/parts")
@CrossOrigin(origins = "*")
public class SparePartController {

    @Autowired
    private SparePartService sparePartService;

    @Autowired
    private SupplierService supplierService;

    public record RegisterWithInvoiceRequest(SparePart part, Long supplierId, Double costPerUnit) {}

    @GetMapping
    public ResponseEntity<List<SparePart>> getAllParts() {
        return ResponseEntity.ok(sparePartService.getAllParts());
    }

    @PostMapping
    public ResponseEntity<?> addPart(@RequestBody SparePart part) {
        // NEW: was missing the try/catch every other write endpoint has —
        // the new duplicate-part-code check in the service would otherwise
        // surface as an unhandled 500 instead of a clean validation message.
        try {
            return ResponseEntity.ok(sparePartService.addPart(part));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // NEW: registering a brand-new part with its first batch of stock
    // previously had no way to record what that stock actually cost or
    // notify Finance — it just appeared in inventory with no paper trail.
    // This wires up SparePartService.processSupplierDelivery(), which
    // already existed but nothing ever called it.
    @PostMapping("/register-with-invoice")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> registerWithInvoice(@RequestBody RegisterWithInvoiceRequest request) {
        if (request.part() == null) return ResponseEntity.badRequest().body("Part details are required.");
        if (request.supplierId() == null)
            return ResponseEntity.badRequest().body("Supplier is required to record an initial purchase.");
        if (request.costPerUnit() == null || request.costPerUnit() <= 0)
            return ResponseEntity.badRequest().body("Cost per unit must be greater than zero.");
        if (request.part().getCurrentStock() == null || request.part().getCurrentStock() <= 0)
            return ResponseEntity.badRequest().body("Initial stock must be greater than zero to record a purchase invoice.");

        try {
            Supplier supplier = supplierService.requireOrderable(request.supplierId(), Supplier.SPARE_PARTS);
            SparePart part = request.part();
            part.setCostPrice(BigDecimal.valueOf(request.costPerUnit()));
            double totalBatchCost = request.costPerUnit() * part.getCurrentStock();

            SparePart saved = sparePartService.processSupplierDelivery(
                    part, supplier, totalBatchCost, supplierService.dueDateFor(supplier)
            );
            return ResponseEntity.ok(saved);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // NEW: Handle Edit requests from the frontend
    @PutMapping("/{id}")
    public ResponseEntity<?> updatePart(@PathVariable Long id, @RequestBody SparePart part) {
        try {
            return ResponseEntity.ok(sparePartService.updatePart(id, part));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // NEW: Handle Delete requests from the frontend
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deletePart(@PathVariable Long id) {
        try {
            sparePartService.deletePart(id);
            return ResponseEntity.ok().body("Part deleted successfully");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PutMapping("/{partId}/deduct")
    public ResponseEntity<?> deductStock(@PathVariable Long partId, @RequestParam int quantity) {
        try {
            sparePartService.deductStock(partId, quantity);
            return ResponseEntity.ok().body("Stock deducted successfully");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}