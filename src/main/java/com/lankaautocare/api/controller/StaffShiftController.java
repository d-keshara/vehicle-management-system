package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.StaffShift;
import com.lankaautocare.api.repository.StaffShiftRepository;
import com.lankaautocare.api.repository.UserAccountRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/roster")
@CrossOrigin(origins = "http://localhost:3000") // Locked to your Next.js frontend
public class StaffShiftController {

    // Roles that build and edit the roster (matches the roster page's isAdmin view).
    private static final String MANAGERS = "'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER', 'SERVICE_CENTER_MANAGER'";
    // Roles that have shifts of their own; customers and suppliers are never rostered.
    private static final String STAFF = MANAGERS + ", 'TECHNICIAN', 'FUEL_ATTENDANT', 'FUEL_STATION_SUPERVISOR', " +
            "'ACCOUNTS_FINANCE_OFFICER', 'INVENTORY_MANAGER', 'CUSTOMER_RELATIONS_OFFICER'";
    // Finance reads any employee's shifts to calculate payroll hours.
    private static final Set<String> CAN_READ_ANY = Set.of(
            "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "SERVICE_CENTER_MANAGER", "ACCOUNTS_FINANCE_OFFICER");
    private static final Set<String> CAN_EDIT_ANY = Set.of(
            "SUPER_ADMIN", "SYSTEM_ADMIN", "EXECUTIVE_OWNER", "SERVICE_CENTER_MANAGER");

    @Autowired
    private StaffShiftRepository staffShiftRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    private static boolean hasAnyRole(Authentication auth, Set<String> roles) {
        return auth.getAuthorities().stream().anyMatch(a -> roles.contains(a.getAuthority()));
    }

    // Shifts store the staff member's name as free text; the frontend writes either the
    // full name or the username there, so accept a match on either.
    private boolean isOwnShift(Authentication auth, String staffName) {
        if (staffName == null) return false;
        if (staffName.equalsIgnoreCase(auth.getName())) return true;
        return userAccountRepository.findByUsername(auth.getName())
                .map(u -> staffName.equalsIgnoreCase(u.getFullName()))
                .orElse(false);
    }

    // --- ADDED: Fetch all scheduled shifts for the main dashboard table ---
    @GetMapping
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ", 'ACCOUNTS_FINANCE_OFFICER')")
    public ResponseEntity<List<StaffShift>> getAllShifts() {
        return ResponseEntity.ok(staffShiftRepository.findAll());
    }

    // Manager assigns a new shift
    @PostMapping("/assign")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<StaffShift> assignShift(@RequestBody StaffShift shift) {
        shift.setShiftId(null);
        return ResponseEntity.ok(staffShiftRepository.save(shift));
    }

    // View who is working on a specific date (Format: YYYY-MM-DD)
    @GetMapping("/date/{date}")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ", 'ACCOUNTS_FINANCE_OFFICER')")
    public ResponseEntity<List<StaffShift>> getShiftsByDate(@PathVariable String date) {
        LocalDate shiftDate = LocalDate.parse(date);
        return ResponseEntity.ok(staffShiftRepository.findByShiftDate(shiftDate));
    }

    // View a specific staff member's schedule — staff may only view their own.
    @GetMapping("/staff/{staffName}")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> getShiftsByStaffName(@PathVariable String staffName) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!hasAnyRole(auth, CAN_READ_ANY) && !isOwnShift(auth, staffName)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("You can only view your own shifts.");
        }
        return ResponseEntity.ok(staffShiftRepository.findByStaffName(staffName));
    }

    // UPDATE: Managers can change any field. Other staff can only acknowledge their
    // own shift (status -> CONFIRMED); everything else in their payload is ignored.
    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> updateShift(@PathVariable Long id, @RequestBody StaffShift updatedShift) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean isManager = hasAnyRole(auth, CAN_EDIT_ANY);

        return staffShiftRepository.findById(id).<ResponseEntity<?>>map(shift -> {
            if (!isManager) {
                if (!isOwnShift(auth, shift.getStaffName())) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("You can only acknowledge your own shifts.");
                }
                if (!"CONFIRMED".equals(updatedShift.getStatus())) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Only a manager can change shift details.");
                }
                shift.setStatus("CONFIRMED");
                staffShiftRepository.save(shift);
                return ResponseEntity.ok().body("Shift acknowledged");
            }

            shift.setStaffName(updatedShift.getStaffName());
            shift.setRole(updatedShift.getRole());
            shift.setShiftDate(updatedShift.getShiftDate());
            shift.setShiftType(updatedShift.getShiftType());
            if (updatedShift.getStatus() != null) {
                shift.setStatus(updatedShift.getStatus());
            }
            staffShiftRepository.save(shift);
            return ResponseEntity.ok().body("Shift updated successfully");
        }).orElseGet(() -> ResponseEntity.badRequest().body("Shift not found"));
    }

    // DELETE: Remove a shift (Admin only)
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> deleteShift(@PathVariable Long id) {
        if (staffShiftRepository.existsById(id)) {
            staffShiftRepository.deleteById(id);
            return ResponseEntity.ok().body("Shift deleted successfully");
        }
        return ResponseEntity.badRequest().body("Shift not found");
    }
}
