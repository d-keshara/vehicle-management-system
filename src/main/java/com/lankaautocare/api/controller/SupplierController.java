package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.SupplierDtos.*;
import com.lankaautocare.api.service.SupplierService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.function.Supplier;

// Supplier master records and supplier portal login management.
// Category rules (e.g., fuel supervisor -> FUEL, inventory manager -> SPARE_PARTS)
// are handled inside SupplierService; the annotations here act as the outer security gate

@RestController
@RequestMapping("/api/suppliers")
public class SupplierController {

    // Roles allowed to onboard or manage suppliers
    private static final String ONBOARDING = "'FUEL_STATION_SUPERVISOR', 'INVENTORY_MANAGER', 'SYSTEM_ADMIN', 'SUPER_ADMIN'";

    // Roles allowed to view staff-level supplier directories and logs
    private static final String STAFF = "'FUEL_STATION_SUPERVISOR', 'INVENTORY_MANAGER', 'SYSTEM_ADMIN', 'SUPER_ADMIN', 'ACCOUNTS_FINANCE_OFFICER', 'EXECUTIVE_OWNER'";

    @Autowired
    private SupplierService supplierService;

    // --- READ ENDPOINTS (Directory, Options, Financials) ---

    // Staff directory view (excludes sensitive bank account numbers) along with caller permissions.
    @GetMapping("/directory")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<List<SupplierDirectoryEntry>> getDirectory() {
        return ResponseEntity.ok(supplierService.getDirectory());
    }


    // Full supplier records including bank details — restricted to Finance officers and Executives/Owners.
    @GetMapping
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<com.lankaautocare.api.entity.Supplier>> getAll() {
        return ResponseEntity.ok(supplierService.getAll());
    }

    // Slim dropdown list for purchase ordering screens: active suppliers approved for a specific category.

    @GetMapping("/options")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'FUEL_STATION_SUPERVISOR', 'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<List<SupplierOption>> getOptions(@RequestParam(required = false) String category) {
        return ResponseEntity.ok(supplierService.getOptions(category));
    }

  //Financial overview of every supplier: current balance, overdue amount, open orders, and refund credits.
    @GetMapping("/financials")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<FinancialsResponse> getFinancials() {
        return ResponseEntity.ok(supplierService.getFinancials());
    }


    // Detailed account statement for a specific supplier.
    @GetMapping("/{id}/statement")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> getStatement(@PathVariable Long id) {
        return handle(() -> supplierService.getStatement(id, false));
    }

    // --- ONBOARDING & MANAGEMENT (Create, Update, Status) ---

    // Create a new supplier record categorized under spare parts or fuel.

    @PostMapping
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> create(@RequestBody SupplierRequest request) {
        return handle(() -> supplierService.create(request));
    }

    // Update existing supplier details.
    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody SupplierRequest request) {
        return handle(() -> supplierService.update(id, request));
    }

    // Change supplier status (e.g., active, suspended, blacklisted) with an audit reason.
    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ", 'ACCOUNTS_FINANCE_OFFICER')")
    public ResponseEntity<?> setStatus(@PathVariable Long id, @RequestBody StatusRequest request) {
        return handle(() -> supplierService.setStatus(id, request.status(), request.reason()));
    }

    // --- FINANCE: Payment details configuration ---

    // Update bank account and payment destination information for a supplier

    @PutMapping("/{id}/payment-details")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> updatePaymentDetails(@PathVariable Long id, @RequestBody PaymentDetailsRequest request) {
        return handle(() -> supplierService.updatePaymentDetails(id, request));
    }
// --- SUPPLIER PORTAL LOGIN MANAGEMENT ---

    // View login user accounts associated with a supplier
    @GetMapping("/{id}/logins")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> getLogins(@PathVariable Long id) {
        return handle(() -> supplierService.getLogins(id));
    }

    // Create a portal login for a supplier. Returns the temporary password ONCE.
    @PostMapping("/{id}/logins")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> createLogin(@PathVariable Long id, @RequestBody CreateLoginRequest request) {
        return handle(() -> supplierService.createLogin(id, request));
    }

    // Reset a supplier portal user's password
    @PostMapping("/logins/{userId}/reset-password")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> resetPassword(@PathVariable Long userId) {
        return handle(() -> supplierService.resetLoginPassword(userId));
    }

    // Email login credentials directly to the supplier with a welcome/reset message.
    @PostMapping("/logins/{userId}/email-credentials")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> emailCredentials(@PathVariable Long userId, @RequestBody EmailCredentialsRequest request) {
        return handle(() -> java.util.Map.of("sentTo",
                supplierService.emailCredentials(userId, request.temporaryPassword(), Boolean.TRUE.equals(request.isReset()))));
    }

    // Activate or deactivate a supplier portal user's login access.
    @PutMapping("/logins/{userId}/active")
    @PreAuthorize("hasAnyAuthority(" + ONBOARDING + ")")
    public ResponseEntity<?> setLoginActive(@PathVariable Long userId, @RequestBody ActiveRequest request) {
        return handle(() -> supplierService.setLoginActive(userId, Boolean.TRUE.equals(request.active())));
    }

    // --- SUPPLIER PORTAL SELF-SERVICE (For logged-in suppliers viewing their own data) ---


    // Get the profile view of the currently logged-in supplier company.
    @GetMapping("/me")
    @PreAuthorize("hasAuthority('SUPPLIER')")
    public ResponseEntity<?> getMine() {
        return handle(() -> SupplierPortalView.of(supplierService.currentSupplier()));
    }

    // Get the account statement (bills, payments, balances, orders, returns) for the currently logged-in supplier.
    @GetMapping("/me/statement")
    @PreAuthorize("hasAuthority('SUPPLIER')")
    public ResponseEntity<?> getMyStatement() {
        return handle(() -> supplierService.getStatement(supplierService.currentSupplier().getId(), true));
    }
    
// Helper utility method to execute controller actions safely, catching security (403) and validation errors (400)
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
