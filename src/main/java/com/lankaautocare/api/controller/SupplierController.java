package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.SupplierDtos.*;
import com.lankaautocare.api.service.SupplierService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.function.Supplier;

// Supplier master and supplier portal logins. The per-category rules
// (fuel supervisor -> FUEL, inventory manager -> SPARE_PARTS, admins -> all,
// Finance -> payment details) live in SupplierService; the annotations here
// are the outer gate.
@RestController
@RequestMapping("/api/suppliers")
public class SupplierController {

    private static final String ONBOARDING = "'FUEL_STATION_SUPERVISOR', 'INVENTORY_MANAGER', 'SYSTEM_ADMIN', 'SUPER_ADMIN'";
    private static final String STAFF = "'FUEL_STATION_SUPERVISOR', 'INVENTORY_MANAGER', 'SYSTEM_ADMIN', 'SUPER_ADMIN', 'ACCOUNTS_FINANCE_OFFICER', 'EXECUTIVE_OWNER'";

    @Autowired
    private SupplierService supplierService;

    // --- Reads ---

    // Staff directory (no bank account numbers) with what the caller may do.
    @GetMapping("/directory")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<List<SupplierDirectoryEntry>> getDirectory() {
        return ResponseEntity.ok(supplierService.getDirectory());
    }

    // Full records including bank details — Finance and the owner.
    @GetMapping
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<com.lankaautocare.api.entity.Supplier>> getAll() {
        return ResponseEntity.ok(supplierService.getAll());
    }

    // Slim list for ordering screens: active suppliers approved for one category.
    @GetMapping("/options")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'FUEL_STATION_SUPERVISOR', 'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<List<SupplierOption>> getOptions(@RequestParam(required = false) String category) {
        return ResponseEntity.ok(supplierService.getOptions(category));
    }

    // Every supplier's balance, overdue amount, open orders and refund credit.
    @GetMapping("/financials")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<FinancialsResponse> getFinancials() {
        return ResponseEntity.ok(supplierService.getFinancials());
    }

    @GetMapping("/{id}/statement")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> getStatement(@PathVariable Long id) {
        return handle(() -> supplierService.getStatement(id, false));
    }

    // --- Onboarding (per category) ---

    @PostMapping
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> create(@RequestBody SupplierRequest request) {
        return handle(() -> supplierService.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody SupplierRequest request) {
        return handle(() -> supplierService.update(id, request));
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ", 'ACCOUNTS_FINANCE_OFFICER')")
    public ResponseEntity<?> setStatus(@PathVariable Long id, @RequestBody StatusRequest request) {
        return handle(() -> supplierService.setStatus(id, request.status(), request.reason()));
    }

    // --- Finance: where and when the supplier is paid ---

    @PutMapping("/{id}/payment-details")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> updatePaymentDetails(@PathVariable Long id, @RequestBody PaymentDetailsRequest request) {
        return handle(() -> supplierService.updatePaymentDetails(id, request));
    }

    // --- Portal logins ---

    @GetMapping("/{id}/logins")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> getLogins(@PathVariable Long id) {
        return handle(() -> supplierService.getLogins(id));
    }

    // Returns the temporary password ONCE (it is also emailed when mail works).
    @PostMapping("/{id}/logins")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> createLogin(@PathVariable Long id, @RequestBody CreateLoginRequest request) {
        return handle(() -> supplierService.createLogin(id, request));
    }

    @PostMapping("/logins/{userId}/reset-password")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> resetPassword(@PathVariable Long userId) {
        return handle(() -> supplierService.resetLoginPassword(userId));
    }

    // Emails the login details with a professional welcome/reset message.
    @PostMapping("/logins/{userId}/email-credentials")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> emailCredentials(@PathVariable Long userId, @RequestBody EmailCredentialsRequest request) {
        return handle(() -> java.util.Map.of("sentTo",
                supplierService.emailCredentials(userId, request.temporaryPassword(), Boolean.TRUE.equals(request.isReset()))));
    }

    @PutMapping("/logins/{userId}/active")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> setLoginActive(@PathVariable Long userId, @RequestBody ActiveRequest request) {
        return handle(() -> supplierService.setLoginActive(userId, Boolean.TRUE.equals(request.active())));
    }

    // --- Supplier portal: the caller's own company only ---

    @GetMapping("/me")
    @PreAuthorize("hasAuthority('SUPPLIER')")
    public ResponseEntity<?> getMine() {
        return handle(() -> SupplierPortalView.of(supplierService.currentSupplier()));
    }

    // The supplier's account statement: bills, payments, balance, orders, returns.
    @GetMapping("/me/statement")
    @PreAuthorize("hasAuthority('SUPPLIER')")
    public ResponseEntity<?> getMyStatement() {
        return handle(() -> supplierService.getStatement(supplierService.currentSupplier().getId(), true));
    }

    private ResponseEntity<?> handle(Supplier<?> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(e.getMessage());
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}
