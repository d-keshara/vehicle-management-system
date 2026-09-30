package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.PumpAssignment;
import com.lankaautocare.api.entity.ShiftHandover;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.PumpAssignmentRepository;
import com.lankaautocare.api.repository.UserAccountRepository;
import com.lankaautocare.api.service.PumpShiftService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// CORS is handled globally by SecurityConfig's CorsConfigurationSource.
@RestController
@RequestMapping("/api/pumps")
public class PumpAssignmentController {

    @Autowired
    private PumpAssignmentRepository pumpAssignmentRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private PumpShiftService pumpShiftService;

    public record AssignRequest(Integer pumpNumber, String attendantUsername, Double openingMeterReading) {}
    public record CountRequest(Double declaredCash, Double closingMeterReading) {}
    public record ReviewRequest(String note) {}

    // The station's pump numbers, so the UI doesn't hard-code them.
    @GetMapping("/numbers")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'FUEL_ATTENDANT', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<Integer>> getPumpNumbers() {
        return ResponseEntity.ok(pumpShiftService.getPumpNumbers());
    }

    @GetMapping("/attendants")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<UserAccount>> getFuelAttendants() {
        List<UserAccount> attendants = userAccountRepository.findAll().stream()
                .filter(u -> "FUEL_ATTENDANT".equalsIgnoreCase(u.getRole()))
                .collect(Collectors.toList());
        return ResponseEntity.ok(attendants);
    }

    @GetMapping("/active")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'FUEL_ATTENDANT', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<PumpAssignment>> getActiveAssignments() {
        return ResponseEntity.ok(pumpAssignmentRepository.findByStatus("ACTIVE"));
    }

    @GetMapping("/handovers")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<ShiftHandover>> getHandovers() {
        return ResponseEntity.ok(pumpShiftService.getAllHandovers());
    }

    // Finance approves a counted shift. A note is required when cash or
    // meter variance is outside tolerance.
    @PutMapping("/handovers/{id}/approve")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> approveHandover(@PathVariable Long id, @RequestBody(required = false) ReviewRequest request) {
        try {
            return ResponseEntity.ok(pumpShiftService.approveHandover(id, request == null ? null : request.note()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Finance sends a shift back to the supervisor for a recount.
    @PutMapping("/handovers/{id}/reject")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> rejectHandover(@PathVariable Long id, @RequestBody(required = false) ReviewRequest request) {
        try {
            return ResponseEntity.ok(pumpShiftService.rejectHandover(id, request == null ? null : request.note()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Supervisor enters the cash count + closing meter for an auto-closed
    // shift, or recounts one Finance rejected.
    @PutMapping("/handovers/{id}/count")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> submitCount(@PathVariable Long id, @RequestBody CountRequest request) {
        try {
            return ResponseEntity.ok(pumpShiftService.submitCount(id, request.declaredCash(), request.closingMeterReading()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PostMapping("/assign")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> assignPump(@RequestBody AssignRequest request) {
        try {
            return ResponseEntity.ok(pumpShiftService.assignPump(
                    request.pumpNumber(), request.attendantUsername(), request.openingMeterReading()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PostMapping("/close-shift/{pumpNumber}")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> closeShift(@PathVariable Integer pumpNumber, @RequestBody CountRequest request) {
        try {
            ShiftHandover h = pumpShiftService.closeShift(pumpNumber, request.declaredCash(), request.closingMeterReading());
            // Not Map.of: it rejects nulls, and the meter fields are null for
            // shifts opened before meter readings existed.
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("expectedCash", h.getExpectedCash());
            body.put("nonCashSales", h.getNonCashSales());
            body.put("declaredCash", h.getDeclaredCash());
            body.put("variance", h.getVariance());
            body.put("meterLiters", h.getMeterLiters());
            body.put("recordedLiters", h.getRecordedLiters());
            body.put("literVariance", h.getLiterVariance());
            body.put("message", "Shift closed. Handover sent to Finance.");
            return ResponseEntity.ok(body);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}
