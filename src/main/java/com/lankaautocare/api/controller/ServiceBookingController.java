package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.dto.ServiceCompletionRequest;
import com.lankaautocare.api.service.ServiceBookingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/bookings")
@CrossOrigin(origins = "*")
public class ServiceBookingController {

    @Autowired
    private ServiceBookingService serviceBookingService;

    @PostMapping
    @PreAuthorize("hasAnyAuthority('CUSTOMER', 'CUSTOMER_RELATIONS_OFFICER', 'SERVICE_CENTER_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<ServiceBooking> createBooking(@RequestBody ServiceBooking booking) {
        return ResponseEntity.ok(serviceBookingService.createBooking(booking));
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('CUSTOMER_RELATIONS_OFFICER', 'SERVICE_CENTER_MANAGER', 'TECHNICIAN', 'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<List<ServiceBooking>> getAllBookings() {
        return ResponseEntity.ok(serviceBookingService.getAllBookings());
    }

    @PutMapping("/{id}/complete")
    @PreAuthorize("hasAnyAuthority('TECHNICIAN', 'SERVICE_CENTER_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<ServiceBooking> completeBooking(
            @PathVariable Long id,
            @RequestBody ServiceCompletionRequest request) {
        return ResponseEntity.ok(serviceBookingService.completeService(id, request.getPartsUsed(), request.getTechnicianNotes(), request.getLaborCharge()));
    }

    // FIXED: Secure Personal Tunnel for Customer Dashboard
    @GetMapping("/my-bookings")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<List<ServiceBooking>> getMyBookings() {
        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();

        // Null-safety check to clear IDE warnings
        if (auth == null || auth.getName() == null) {
            return ResponseEntity.status(401).build();
        }

        String currentUsername = auth.getName();

        // Securely filters using the actual getCustomerUsername() field from your entity
        List<ServiceBooking> myBookings = serviceBookingService.getAllBookings().stream()
                .filter(b -> currentUsername.equalsIgnoreCase(b.getCustomerUsername()))
                .toList();

        return ResponseEntity.ok(myBookings);
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyAuthority('TECHNICIAN', 'SERVICE_CENTER_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<ServiceBooking> updateLiveStatus(
            @PathVariable Long id,
            @RequestParam String status,
            @RequestParam(required = false) Long technicianId) {
        return ResponseEntity.ok(serviceBookingService.updateJobStatus(id, status, technicianId));
    }

    @PutMapping("/{id}/pay")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<ServiceBooking> settlePayment(@PathVariable Long id) {
        return ResponseEntity.ok(serviceBookingService.settlePayment(id));
    }

    @GetMapping("/active-jobs")
    @PreAuthorize("hasAnyAuthority('TECHNICIAN', 'SERVICE_CENTER_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<List<ServiceBooking>> getActiveJobs() {
        return ResponseEntity.ok(serviceBookingService.getActiveWorkshopJobs());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('SERVICE_CENTER_MANAGER', 'SUPER_ADMIN')")
    public ResponseEntity<?> cancelBooking(@PathVariable Long id) {
        try {
            serviceBookingService.deleteBooking(id);
            return ResponseEntity.ok().body("Booking successfully cancelled and removed from the queue.");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}