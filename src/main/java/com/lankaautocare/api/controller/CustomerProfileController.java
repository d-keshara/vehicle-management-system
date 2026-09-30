package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.service.CustomerProfileService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/customers")
public class CustomerProfileController {

    private static final String CRM_STAFF = "'CUSTOMER_RELATIONS_OFFICER', 'SUPER_ADMIN', 'SYSTEM_ADMIN'";

    @Autowired
    private CustomerProfileService customerProfileService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    private static String currentUsername() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    // --- CRO / admin ---------------------------------------------------------

    @PostMapping
    @PreAuthorize("hasAnyAuthority(" + CRM_STAFF + ")")
    public ResponseEntity<?> registerCustomer(@RequestBody CustomerProfile customer) {
        return run(() -> customerProfileService.registerCustomer(customer));
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority(" + CRM_STAFF + ", 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<CustomerProfile>> getAllCustomers() {
        return ResponseEntity.ok(customerProfileService.getAllCustomers());
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + CRM_STAFF + ")")
    public ResponseEntity<?> updateCustomer(@PathVariable Long id, @RequestBody CustomerProfile changes) {
        return run(() -> customerProfileService.updateCustomer(id, changes));
    }

    // Full service history: profile, bookings, tickets, spend and loyalty.
    @GetMapping("/{id}/history")
    @PreAuthorize("hasAnyAuthority(" + CRM_STAFF + ", 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> getHistory(@PathVariable Long id) {
        return run(() -> customerProfileService.getHistory(id));
    }

    // --- Signed-in customer ----------------------------------------------------

    // 404 (not 400) when the customer hasn't completed their profile yet, so the
    // UI can offer the "complete your profile" form.
    @GetMapping("/my-profile")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> getMyProfile() {
        return customerProfileService.findForUser(currentUsername())
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).body("PROFILE_INCOMPLETE"));
    }

    @PostMapping("/my-profile")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> createMyProfile(@RequestBody CustomerProfile details) {
        return run(() -> customerProfileService.createOwnProfile(currentUsername(), details.getVehicleRegNo(), details.getContactNumber()));
    }

    @PutMapping("/my-profile")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> updateMyProfile(@RequestBody CustomerProfile changes) {
        return run(() -> customerProfileService.updateOwnProfile(currentUsername(), changes));
    }
}
