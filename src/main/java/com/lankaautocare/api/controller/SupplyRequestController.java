package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.AccountsPayable;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.Supplier;
import com.lankaautocare.api.entity.SupplyRequest;
import com.lankaautocare.api.repository.AccountsPayableRepository;
import com.lankaautocare.api.repository.SupplyRequestRepository;
import com.lankaautocare.api.service.AuditLogService;
import com.lankaautocare.api.service.SparePartService;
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
// REST Controller for managing Spare-Parts Purchase Orders (Supply Requests).
// Suppliers are picked from the supplier master database.
@RestController
@RequestMapping("/api/supply")
public class SupplyRequestController {

    @Autowired
    private SupplyRequestRepository supplyRequestRepository;

    @Autowired
    private SparePartService sparePartService;

    @Autowired
    private AccountsPayableRepository accountsPayableRepository;

    @Autowired
    private SupplierService supplierService;

    @Autowired
    private AuditLogService auditLogService;

    // Only these fields come from the client. Binding the entity directly
    // let a caller send an id (overwriting another order) or a status.
    // DTO records to capture only expected incoming fields securely from the client.
    public record OrderRequest(Long supplierId, String partCode, Integer quantityRequested, Double agreedUnitPrice) {}
    public record DispatchRequest(Double confirmedUnitPrice) {}
    public record CancelRequest(String reason) {}
    public record ReceiveRequest(Double newRetailPrice) {}

    // 1. Fetch orders. A supplier sees only its own company's orders
    // (matched by supplier id, not by a name string); Finance sees all of
    // them read-only, since every order is a future liability.
    @GetMapping
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPPLIER', 'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> getRequests() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (SupplierService.isSupplier(auth)) {
            try {
                return ResponseEntity.ok(supplyRequestRepository.findBySupplierId(supplierService.currentSupplier().getId()));
            } catch (RuntimeException e) {
                return ResponseEntity.badRequest().body(e.getMessage());
            }
        }
        return ResponseEntity.ok(supplyRequestRepository.findAll());
    }

    // 2. Manager creates PO — only to an ACTIVE supplier approved for spare parts.
    @PostMapping("/order")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> placeOrder(@RequestBody OrderRequest request) {
        // Validate requested quantity
        if (request.quantityRequested() == null || request.quantityRequested() <= 0)
            return ResponseEntity.badRequest().body("Quantity must be greater than zero.");

        // Validate agreed unit price
        if (request.agreedUnitPrice() == null || request.agreedUnitPrice() <= 0)
            return ResponseEntity.badRequest().body("Agreed unit price must be greater than zero.");

        // Check if the part exists in the spare parts catalog
        Optional<SparePart> partOpt = sparePartService.findByCode(request.partCode());
        if (partOpt.isEmpty())
            return ResponseEntity.badRequest().body("No part with code " + request.partCode() + " exists in the catalog.");

        // Check if the spare part is active and not discontinued
        if (!partOpt.get().getActive())
            return ResponseEntity.badRequest().body(partOpt.get().getName() + " is discontinued and can't be reordered.");

        // Validate that the supplier exists and is approved for spare parts
        Supplier supplier;
        try {
            supplier = supplierService.requireOrderable(request.supplierId(), Supplier.SPARE_PARTS);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }

        // Build and save the new purchase order
        SparePart part = partOpt.get();
        SupplyRequest order = new SupplyRequest();
        order.setSupplierId(supplier.getId());
        order.setSupplierName(supplier.getCompanyName());
        order.setPartCode(part.getPartCode());
        order.setPartName(part.getName());
        order.setCategory(part.getCategory());
        order.setQuantityRequested(request.quantityRequested());
        order.setAgreedUnitPrice(request.agreedUnitPrice());
        order.setTotalExpectedValue(request.quantityRequested() * request.agreedUnitPrice());
        order.setStatus("PENDING_DISPATCH");
        return ResponseEntity.ok(supplyRequestRepository.save(order));
    }

    // 3. Supplier dispatches order — and CONFIRMS the real price here. The
    // manager's "Agreed Unit Price" when placing the order is only a target
    // estimate; the supplier is the one who actually knows their real cost,
    // so this is where that number becomes authoritative. If the supplier
    // doesn't send a price (no change needed), the manager's original
    // estimate is kept as-is.
    @Transactional
    @PutMapping("/{id}/dispatch")
    @PreAuthorize("hasAnyAuthority('SUPPLIER', 'SUPER_ADMIN')")

    // Fetch order with a database lock to prevent concurrency issues
    public ResponseEntity<?> dispatchOrder(@PathVariable Long id, @RequestBody(required = false) DispatchRequest request) {
        Optional<SupplyRequest> reqOpt = supplyRequestRepository.findByIdForUpdate(id);
        if (reqOpt.isEmpty()) return ResponseEntity.badRequest().body("Order not found.");
        SupplyRequest req = reqOpt.get();

        // Ensure only the assigned supplier can dispatch this order
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (SupplierService.isSupplier(auth)) {
            try {
                supplierService.assertOwnedByCurrentSupplier(req.getSupplierId());
            } catch (SecurityException e) {
                return ResponseEntity.status(403).body(e.getMessage());
            } catch (RuntimeException e) {
                return ResponseEntity.badRequest().body(e.getMessage());
            }
        }

        // Ensure the order is in the correct state to be dispatched
        if (!"PENDING_DISPATCH".equals(req.getStatus()))
            return ResponseEntity.badRequest().body("Only orders awaiting dispatch can be dispatched.");

        // Update with the supplier's confirmed real price if provided
        if (request != null && request.confirmedUnitPrice() != null) {
            if (request.confirmedUnitPrice() <= 0) return ResponseEntity.badRequest().body("Confirmed price must be greater than zero.");

            // Log an audit trail if the price changed at dispatch time
            if (Math.abs(request.confirmedUnitPrice() - req.getAgreedUnitPrice()) > 0.005) {
                auditLogService.logAction("PARTS_PRICE_CONFIRMED", String.format(
                        "Supplier %s changed PO-%05d unit price from Rs.%.2f to Rs.%.2f at dispatch.",
                        auth.getName(), req.getId(), req.getAgreedUnitPrice(), request.confirmedUnitPrice()));
            }
            req.setAgreedUnitPrice(request.confirmedUnitPrice());
            req.setTotalExpectedValue(req.getQuantityRequested() * request.confirmedUnitPrice());
        }
        req.setStatus("DISPATCHED");
        return ResponseEntity.ok(supplyRequestRepository.save(req));
    }

    // 3b. Manager cancels an order before it is dispatched by the supplier.
    @Transactional
    @PutMapping("/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> cancelOrder(@PathVariable Long id, @RequestBody(required = false) CancelRequest request) {

        // Validate cancellation reason length
        String reason = request == null || request.reason() == null ? "" : request.reason().trim();
        if (reason.length() < 5 || reason.length() > 200)
            return ResponseEntity.badRequest().body("Give a reason for cancelling (5 to 200 characters).");

        // Fetch order with a lock
        Optional<SupplyRequest> reqOpt = supplyRequestRepository.findByIdForUpdate(id);
        if (reqOpt.isEmpty()) return ResponseEntity.badRequest().body("Order not found.");
        SupplyRequest req = reqOpt.get();

        // Can only cancel orders that are still pending dispatch
        if (!"PENDING_DISPATCH".equals(req.getStatus()))
            return ResponseEntity.badRequest().body("Only orders the supplier hasn't dispatched yet can be cancelled.");
        req.setStatus("CANCELLED");
        SupplyRequest saved = supplyRequestRepository.save(req);

        // Record cancellation in audit logs
        auditLogService.logAction("PARTS_ORDER_CANCELLED", String.format("PO-%05d (%s x%d from %s) cancelled: %s",
                req.getId(), req.getPartName(), req.getQuantityRequested(), req.getSupplierName(), reason));
        return ResponseEntity.ok(saved);
    }

    // 4. Manager receives order -> Triggers Inventory update & Finance Accounts Payable automation.
    @Transactional
    @PutMapping("/{id}/receive")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> receiveOrder(@PathVariable Long id, @RequestBody(required = false) ReceiveRequest request) {

        // Locked: prevents double-clicks from adding stock or generating duplicate invoices
        Optional<SupplyRequest> reqOpt = supplyRequestRepository.findByIdForUpdate(id);
        if (reqOpt.isEmpty()) return ResponseEntity.badRequest().body("Order not found.");

        SupplyRequest req = reqOpt.get();

        // Ensure the order was previously dispatched
        if (!"DISPATCHED".equals(req.getStatus())) {
            return ResponseEntity.badRequest().body("Only dispatched orders can be received.");
        }

        // Update order status to received
        req.setStatus("RECEIVED");
        supplyRequestRepository.save(req);

        // AUTOMATION A: Update live inventory stock levels (recorded as a PURCHASE movement)
        boolean inventoryUpdated = sparePartService.receivePurchase(
                req.getPartCode(), req.getQuantityRequested(), req.getAgreedUnitPrice(),
                request == null ? null : request.newRetailPrice(),
                String.format("PO-%05d", req.getId())).isPresent();

        // AUTOMATION B: Create Accounts Payable invoice for Finance department
        AccountsPayable invoice = new AccountsPayable();
        invoice.setSupplierName(req.getSupplierName());
        invoice.setSupplierId(req.getSupplierId());
        invoice.setSupplyCategory("SPARE_PARTS");
        invoice.setTotalInvoiceAmount(req.getTotalExpectedValue());
        invoice.setAmountPaid(0.0);
        invoice.setStatus("UNPAID");

        //Calculate due date based on supplier payment terms, or default to 30 days
        invoice.setDueDate(req.getSupplierId() != null
                ? supplierService.dueDateFor(supplierService.require(req.getSupplierId()))
                : java.time.LocalDate.now().plusDays(30));
        AccountsPayable saved = accountsPayableRepository.save(invoice);

        // Handle warning if part code matched no active catalog item
        if (!inventoryUpdated) {
            return ResponseEntity.ok(
                    "Order received and invoice #" + saved.getInvoiceId() + " (Rs." + req.getTotalExpectedValue() + ") sent to Finance, " +
                            "but NO PART matched code \"" + req.getPartCode() + "\" — inventory was NOT updated. " +
                            "Check the part code and adjust stock manually."
            );
        }
        return ResponseEntity.ok("Order received. Inventory updated and invoice #" + saved.getInvoiceId() + " sent to Finance.");
    }
}
