package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.PumpAssignment;
import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.ShiftHandover;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.PumpAssignmentRepository;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.ShiftHandoverRepository;
import com.lankaautocare.api.repository.UserAccountRepository;
import com.lankaautocare.api.service.AuditLogService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/pumps")
@CrossOrigin(origins = "*")
public class PumpAssignmentController {

    @Autowired
    private PumpAssignmentRepository pumpAssignmentRepository;

    @Autowired
    private FuelSaleRepository fuelSaleRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private ShiftHandoverRepository shiftHandoverRepository; // NEW: Injected Repository

    @Autowired
    private AuditLogService auditLogService;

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

    // NEW: Allow Finance to fetch pending shift handovers
    @GetMapping("/handovers")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'FUEL_STATION_SUPERVISOR' , 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<ShiftHandover>> getPendingHandovers() {
        return ResponseEntity.ok(shiftHandoverRepository.findAll());
    }

    // NEW: Allow Finance to approve a shift
    @PutMapping("/handovers/{id}/approve")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> approveHandover(@PathVariable Long id) {
        ShiftHandover handover = shiftHandoverRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Handover report not found."));

        handover.setStatus("APPROVED");
        shiftHandoverRepository.save(handover);

        String auditor = SecurityContextHolder.getContext().getAuthentication().getName();
        auditLogService.logAction("HANDOVER_APPROVED", "Finance Officer " + auditor + " approved shift handover ID " + id);

        return ResponseEntity.ok().body("Handover securely approved and moved to corporate ledger.");
    }

    @PostMapping("/assign")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> assignPump(@RequestBody PumpAssignment assignment) {
        List<PumpAssignment> existingPump = pumpAssignmentRepository.findByPumpNumberAndStatus(assignment.getPumpNumber(), "ACTIVE");
        for (PumpAssignment p : existingPump) {
            p.setStatus("ENDED");
            pumpAssignmentRepository.save(p);
        }

        List<PumpAssignment> existingAttendant = pumpAssignmentRepository.findByAttendantUsernameAndStatus(assignment.getAttendantUsername(), "ACTIVE");
        for (PumpAssignment p : existingAttendant) {
            p.setStatus("ENDED");
            pumpAssignmentRepository.save(p);
        }

        assignment.setStatus("ACTIVE");
        PumpAssignment saved = pumpAssignmentRepository.save(assignment);

        String currentManager = SecurityContextHolder.getContext().getAuthentication().getName();
        auditLogService.logAction("PUMP_ALLOCATED", "Supervisor " + currentManager + " assigned Attendant " + assignment.getAttendantUsername() + " to Pump " + assignment.getPumpNumber());

        return ResponseEntity.ok(saved);
    }

    @PostMapping("/close-shift/{pumpNumber}")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> closeShift(@PathVariable Integer pumpNumber, @RequestBody Map<String, Double> payload) {
        Double declaredCash = payload.getOrDefault("declaredCash", 0.0);

        List<PumpAssignment> existing = pumpAssignmentRepository.findByPumpNumberAndStatus(pumpNumber, "ACTIVE");
        if (existing.isEmpty()) {
            return ResponseEntity.badRequest().body("No active shift found on Pump " + pumpNumber);
        }

        PumpAssignment assignment = existing.get(0);
        String supervisor = SecurityContextHolder.getContext().getAuthentication().getName();

        List<FuelSale> shiftSales = fuelSaleRepository.findAll().stream()
                .filter(s -> assignment.getAttendantUsername().equals(s.getAttendantName()))
                .filter(s -> s.getSaleDate() != null && s.getSaleDate().isAfter(assignment.getShiftStartedAt()))
                .collect(Collectors.toList());

        double expectedCash = shiftSales.stream().mapToDouble(FuelSale::getTotalCost).sum();
        double variance = declaredCash - expectedCash;

        assignment.setStatus("ENDED");
        pumpAssignmentRepository.save(assignment);

        // NEW: Generate the Financial Document
        ShiftHandover handover = new ShiftHandover();
        handover.setPumpNumber(pumpNumber);
        handover.setAttendantUsername(assignment.getAttendantUsername());
        handover.setSupervisorUsername(supervisor);
        handover.setShiftStartedAt(assignment.getShiftStartedAt());
        handover.setShiftEndedAt(LocalDateTime.now());
        handover.setExpectedCash(expectedCash);
        handover.setDeclaredCash(declaredCash);
        handover.setVariance(variance);
        shiftHandoverRepository.save(handover);

        String logMsg = String.format("User %s closed Pump %d shift for %s. Expected: Rs.%.2f, Declared: Rs.%.2f, Variance: Rs.%.2f",
                supervisor, pumpNumber, assignment.getAttendantUsername(), expectedCash, declaredCash, variance);
        auditLogService.logAction(variance == 0 ? "SHIFT_BALANCED" : "SHIFT_VARIANCE", logMsg);

        return ResponseEntity.ok().body(Map.of(
                "expectedCash", expectedCash,
                "declaredCash", declaredCash,
                "variance", variance,
                "message", "Shift closed. Document dispatched to Finance."
        ));
    }
}