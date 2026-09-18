package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.ServiceBooking;
import com.lankaautocare.api.dto.ServiceCompletionRequest;
import com.lankaautocare.api.service.ServiceBookingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/bookings")
@CrossOrigin(origins = "*")
public class ServiceBookingController {

    @Autowired
    private ServiceBookingService serviceBookingService;

    // 1. CREATE: Submit a new booking request
    @PostMapping
    public ResponseEntity<ServiceBooking> createBooking(@RequestBody ServiceBooking booking) {
        ServiceBooking savedBooking = serviceBookingService.createBooking(booking);
        return ResponseEntity.ok(savedBooking);
    }

    // 2. READ: Get all bookings
    @GetMapping
    public ResponseEntity<List<ServiceBooking>> getAllBookings() {
        return ResponseEntity.ok(serviceBookingService.getAllBookings());
    }

    // 3. UPDATE: Complete service and deduct parts (Sprint 2)
    @PutMapping("/{id}/complete")
    public ResponseEntity<ServiceBooking> completeBooking(
            @PathVariable Long id,
            @RequestBody ServiceCompletionRequest request) {

        ServiceBooking updatedBooking = serviceBookingService.completeService(id, request.getPartsUsed());
        return ResponseEntity.ok(updatedBooking);
    }
    // 4. UPDATE: Live workshop status tracking with Technician Assignment
    @PutMapping("/{id}/status")
    public ResponseEntity<ServiceBooking> updateLiveStatus(
            @PathVariable Long id,
            @RequestParam String status,
            @RequestParam(required = false) Long technicianId) {

        ServiceBooking updatedBooking = serviceBookingService.updateJobStatus(id, status, technicianId);
        return ResponseEntity.ok(updatedBooking);
    }

    // 5. READ: Get active jobs for the live dashboard
    @GetMapping("/active-jobs")
    public ResponseEntity<List<ServiceBooking>> getActiveJobs() {
        return ResponseEntity.ok(serviceBookingService.getActiveWorkshopJobs());
    }
    // 6. DELETE: Cancel booking endpoint
    @DeleteMapping("/{id}")
    public ResponseEntity<?> cancelBooking(@PathVariable Long id) {
        try {
            serviceBookingService.deleteBooking(id);
            return ResponseEntity.ok().body("Booking successfully cancelled and removed from the queue.");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}