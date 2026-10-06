package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.ServiceCompletionRequest;
import com.lankaautocare.api.service.ServiceBookingService;
import com.lankaautocare.api.service.ServiceBookingService.AssignRequest;
import com.lankaautocare.api.service.ServiceBookingService.BookingRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Map;
import java.util.function.Supplier;

// Requests are whitelisted records — the old endpoint saved the posted entity
// as-is, so a customer could create a booking already marked PAID. Who may do
// what to which job is enforced in ServiceBookingService.
@RestController
@RequestMapping("/api/bookings")
public class ServiceBookingController {

    private static final String MANAGERS = "'SERVICE_CENTER_MANAGER', 'SUPER_ADMIN', 'SYSTEM_ADMIN'";
    private static final String WORKSHOP = MANAGERS + ", 'TECHNICIAN'";
    private static final String STAFF_READERS = WORKSHOP + ", 'CUSTOMER_RELATIONS_OFFICER', 'ACCOUNTS_FINANCE_OFFICER', 'EXECUTIVE_OWNER'";

    @Autowired
    private ServiceBookingService serviceBookingService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        } catch (RuntimeException e) {
            // e.g. insufficient stock, or a concurrent stock change (409)
            return com.lankaautocare.api.config.ApiExceptionHandler.toResponse(e);
        }
    }

    private static String field(Map<String, String> body, String key) {
        return body == null ? null : body.get(key);
    }

    // --- Booking ---

    @PostMapping
    @PreAuthorize("hasAnyAuthority('CUSTOMER', 'CUSTOMER_RELATIONS_OFFICER', " + MANAGERS + ")")
    public ResponseEntity<?> createBooking(@RequestBody BookingRequest request) {
        return run(() -> serviceBookingService.createBooking(request));
    }

    @GetMapping("/vehicle-owner")
    @PreAuthorize("hasAnyAuthority('CUSTOMER_RELATIONS_OFFICER', " + MANAGERS + ")")
    public ResponseEntity<?> vehicleOwner(@RequestParam String vehicleRegNo) {
        return run(() -> serviceBookingService.vehicleOwner(vehicleRegNo));
    }

    @GetMapping("/availability")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<?> availability(@RequestParam String date, @RequestParam Long packageId) {
        return run(() -> serviceBookingService.availability(LocalDate.parse(date), packageId));
    }

    @GetMapping("/rules")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<?> rules() {
        return run(serviceBookingService::bookingRules);
    }

    // --- Reading ---

    @GetMapping
    @PreAuthorize("hasAnyAuthority(" + STAFF_READERS + ")")
    public ResponseEntity<?> getAllBookings() {
        return run(serviceBookingService::getAllBookings);
    }

    @GetMapping("/my-bookings")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> getMyBookings() {
        return run(serviceBookingService::myBookings);
    }

    @GetMapping("/my-jobs")
    @PreAuthorize("hasAuthority('TECHNICIAN')")
    public ResponseEntity<?> getMyJobs() {
        return run(serviceBookingService::myJobs);
    }

    @GetMapping("/active-jobs")
    @PreAuthorize("hasAnyAuthority(" + WORKSHOP + ")")
    public ResponseEntity<?> getActiveJobs() {
        return run(serviceBookingService::getActiveWorkshopJobs);
    }

    @GetMapping("/vehicle/{regNo}/history")
    @PreAuthorize("hasAnyAuthority(" + WORKSHOP + ", 'CUSTOMER_RELATIONS_OFFICER')")
    public ResponseEntity<?> vehicleHistory(@PathVariable String regNo) {
        return run(() -> serviceBookingService.vehicleHistory(regNo));
    }

    @GetMapping("/{id}/events")
    @PreAuthorize("hasAnyAuthority('CUSTOMER', " + STAFF_READERS + ")")
    public ResponseEntity<?> timeline(@PathVariable Long id) {
        return run(() -> serviceBookingService.timeline(id));
    }

    @GetMapping("/{id}/assignment-options")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> assignmentOptions(@PathVariable Long id) {
        return run(() -> serviceBookingService.assignmentOptions(id));
    }

    // --- Workflow ---

    @PutMapping("/{id}/assign")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> assign(@PathVariable Long id, @RequestBody AssignRequest request) {
        return run(() -> serviceBookingService.assign(id, request));
    }

    @PutMapping("/{id}/start")
    @PreAuthorize("hasAnyAuthority(" + WORKSHOP + ")")
    public ResponseEntity<?> start(@PathVariable Long id) {
        return run(() -> serviceBookingService.start(id));
    }

    @PutMapping("/{id}/delay")
    @PreAuthorize("hasAnyAuthority(" + WORKSHOP + ")")
    public ResponseEntity<?> delay(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        return run(() -> serviceBookingService.delay(id, field(body, "reason")));
    }

    @PutMapping("/{id}/resume")
    @PreAuthorize("hasAnyAuthority(" + WORKSHOP + ")")
    public ResponseEntity<?> resume(@PathVariable Long id) {
        return run(() -> serviceBookingService.resume(id));
    }

    @PutMapping("/{id}/complete")
    @PreAuthorize("hasAnyAuthority(" + WORKSHOP + ")")
    public ResponseEntity<?> completeBooking(@PathVariable Long id, @RequestBody ServiceCompletionRequest request) {
        return run(() -> serviceBookingService.completeService(id, request.getPartsUsed(), request.getTechnicianNotes(), request.getLaborCharge()));
    }

    @PutMapping("/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('CUSTOMER', 'CUSTOMER_RELATIONS_OFFICER', " + MANAGERS + ")")
    public ResponseEntity<?> cancel(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        return run(() -> serviceBookingService.cancel(id, field(body, "reason")));
    }

    @PutMapping("/{id}/reschedule")
    @PreAuthorize("hasAnyAuthority('CUSTOMER', 'CUSTOMER_RELATIONS_OFFICER', " + MANAGERS + ")")
    public ResponseEntity<?> reschedule(@PathVariable Long id, @RequestBody Map<String, String> body) {
        return run(() -> serviceBookingService.reschedule(id, field(body, "preferredDate")));
    }

    @PutMapping("/{id}/requeue")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> requeue(@PathVariable Long id) {
        return run(() -> serviceBookingService.requeue(id));
    }

    // Release the vehicle to the customer (only after the bill is paid).
    @PutMapping("/{id}/handover")
    @PreAuthorize("hasAnyAuthority('CUSTOMER_RELATIONS_OFFICER', " + MANAGERS + ")")
    public ResponseEntity<?> handOver(@PathVariable Long id) {
        return run(() -> serviceBookingService.handOver(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> deleteBooking(@PathVariable Long id) {
        return run(() -> {
            serviceBookingService.deleteBooking(id);
            return "Cancelled booking removed.";
        });
    }
}
