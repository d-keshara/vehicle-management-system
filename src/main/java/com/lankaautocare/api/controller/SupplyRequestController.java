package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.AccountsPayable;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.SupplyRequest;
import com.lankaautocare.api.repository.AccountsPayableRepository;
import com.lankaautocare.api.repository.SparePartRepository;
import com.lankaautocare.api.repository.SupplyRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/supply")
@CrossOrigin(origins = "*")
public class SupplyRequestController {

    @Autowired
    private SupplyRequestRepository supplyRequestRepository;

    @Autowired
    private SparePartRepository sparePartRepository;

    @Autowired
    private AccountsPayableRepository accountsPayableRepository;

    // 1. Fetch Requests (Manager sees all, Supplier sees their own)
    @GetMapping
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPPLIER', 'SUPER_ADMIN')")
    public ResponseEntity<List<SupplyRequest>> getRequests() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        // Fix: Clean check preventing NullPointer & redundancy warnings
        boolean isSupplier = auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "SUPPLIER".equals(a.getAuthority()));

        if (isSupplier) {
            return ResponseEntity.ok(supplyRequestRepository.findBySupplierName(auth.getName()));
        }
        return ResponseEntity.ok(supplyRequestRepository.findAll());
    }

    // 2. Manager creates PO
    @PostMapping("/order")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<SupplyRequest> placeOrder(@RequestBody SupplyRequest request) {
        request.setTotalExpectedValue(request.getQuantityRequested() * request.getAgreedUnitPrice());
        return ResponseEntity.ok(supplyRequestRepository.save(request));
    }

    // 3. Supplier dispatches order
    @PutMapping("/{id}/dispatch")
    @PreAuthorize("hasAnyAuthority('SUPPLIER', 'SUPER_ADMIN')")
    public ResponseEntity<?> dispatchOrder(@PathVariable Long id) {
        Optional<SupplyRequest> reqOpt = supplyRequestRepository.findById(id);
        if (reqOpt.isPresent()) {
            SupplyRequest req = reqOpt.get();
            req.setStatus("DISPATCHED");
            return ResponseEntity.ok(supplyRequestRepository.save(req));
        }
        return ResponseEntity.badRequest().body("Order not found.");
    }

    // 4. Manager receives order -> Triggers Inventory & Finance Automation
    @PutMapping("/{id}/receive")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> receiveOrder(@PathVariable Long id) {
        Optional<SupplyRequest> reqOpt = supplyRequestRepository.findById(id);
        if (reqOpt.isPresent()) {
            SupplyRequest req = reqOpt.get();
            if (!"DISPATCHED".equals(req.getStatus())) {
                return ResponseEntity.badRequest().body("Only dispatched orders can be received.");
            }

            req.setStatus("RECEIVED");
            supplyRequestRepository.save(req);

            // AUTOMATION A: Update Live Inventory Stock
            Optional<SparePart> partOpt = sparePartRepository.findAll().stream()
                    .filter(p -> p.getPartCode().equalsIgnoreCase(req.getPartCode()))
                    .findFirst();

            if (partOpt.isPresent()) {
                SparePart part = partOpt.get();
                part.setCurrentStock(part.getCurrentStock() + req.getQuantityRequested());
                sparePartRepository.save(part);
            }

            // AUTOMATION B: Generate Accounts Payable Invoice
            AccountsPayable invoice = new AccountsPayable();
            invoice.setSupplierName(req.getSupplierName());
            invoice.setSupplyCategory("SPARE_PARTS");
            invoice.setTotalInvoiceAmount(req.getTotalExpectedValue());
            invoice.setAmountPaid(0.0);
            invoice.setStatus("UNPAID");

            // Direct LocalDate assignment matches AccountsPayable signature
            invoice.setDueDate(LocalDate.now().plusDays(30));

            accountsPayableRepository.save(invoice);

            return ResponseEntity.ok("Order received. Inventory updated and Finance ledger notified.");
        }
        return ResponseEntity.badRequest().body("Order not found.");
    }
}