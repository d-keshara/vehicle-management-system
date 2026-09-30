package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.LoyaltySettings;
import com.lankaautocare.api.service.LoyaltyService;
import com.lankaautocare.api.service.LoyaltySettingsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.function.Supplier;

@RestController
@RequestMapping("/api/loyalty")
public class LoyaltyController {

    private static final String CRM_STAFF = "'CUSTOMER_RELATIONS_OFFICER', 'SUPER_ADMIN', 'SYSTEM_ADMIN'";

    public record AdjustRequest(Integer points, String reason) {}

    @Autowired
    private LoyaltyService loyaltyService;

    @Autowired
    private LoyaltySettingsService settingsService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Membership overview for the CRM desk.
    @GetMapping("/summary")
    @PreAuthorize("hasAnyAuthority(" + CRM_STAFF + ", 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> summary() {
        return run(loyaltyService::summary);
    }

    @GetMapping("/customers/{customerId}/transactions")
    @PreAuthorize("hasAnyAuthority(" + CRM_STAFF + ", 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> transactions(@PathVariable Long customerId) {
        return run(() -> loyaltyService.transactionsFor(customerId));
    }

    @PostMapping("/customers/{customerId}/adjust")
    @PreAuthorize("hasAnyAuthority(" + CRM_STAFF + ")")
    public ResponseEntity<?> adjust(@PathVariable Long customerId, @RequestBody AdjustRequest request) {
        return run(() -> loyaltyService.adjust(customerId, request.points() == null ? 0 : request.points(), request.reason()));
    }

    // Credits points for paid bookings that were never credited. Safe to repeat.
    @PostMapping("/sync")
    @PreAuthorize("hasAnyAuthority(" + CRM_STAFF + ")")
    public ResponseEntity<?> sync() {
        return run(loyaltyService::syncPaidBookings);
    }

    // Programme rules: earn rate and tier thresholds. Readable by any signed-in user
    // (customers see "1 point per Rs. X" and their next tier), editable by the CRO.
    @GetMapping("/settings")
    public ResponseEntity<?> getSettings() {
        return run(settingsService::get);
    }

    @PutMapping("/settings")
    @PreAuthorize("hasAnyAuthority('CUSTOMER_RELATIONS_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> updateSettings(@RequestBody LoyaltySettings changes) {
        return run(() -> settingsService.update(changes));
    }

    // The signed-in customer's own points history.
    @GetMapping("/my-transactions")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> myTransactions() {
        return run(() -> loyaltyService.myTransactions(SecurityContextHolder.getContext().getAuthentication().getName()));
    }
}
