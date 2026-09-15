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
    // 4. UPDATE: Live workshop status tracking
    @PutMapping("/{id}/status")
    public ResponseEntity<ServiceBooking> updateLiveStatus(
            @PathVariable Long id,
            @RequestParam String status) {

        ServiceBooking updatedBooking = serviceBookingService.updateJobStatus(id, status);
        return ResponseEntity.ok(updatedBooking);
    }

    // 5. READ: Get active jobs for the live dashboard
    @GetMapping("/active-jobs")
    public ResponseEntity<List<ServiceBooking>> getActiveJobs() {
        return ResponseEntity.ok(serviceBookingService.getActiveWorkshopJobs());
    }
}