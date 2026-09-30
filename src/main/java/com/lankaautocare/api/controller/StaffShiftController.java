package com.lankaautocare.api.controller;

import com.lankaautocare.api.service.RosterService;
import com.lankaautocare.api.service.RosterService.AttendanceCorrection;
import com.lankaautocare.api.service.RosterService.LeaveRequest;
import com.lankaautocare.api.service.RosterService.ShiftRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import java.util.function.Supplier;

// Staff Shift & Resource Allocation. Which roles each manager may schedule, and
// that staff only touch their own shifts/leave, is enforced in RosterService.
@RestController
@RequestMapping("/api/roster")
@CrossOrigin(origins = "http://localhost:3000") // Locked to your Next.js frontend
public class StaffShiftController {

    // Every rostered role (plus admins/owner who oversee the roster).
    private static final String STAFF = "'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER', 'SERVICE_CENTER_MANAGER', "
            + "'TECHNICIAN', 'FUEL_ATTENDANT', 'FUEL_STATION_SUPERVISOR', 'ACCOUNTS_FINANCE_OFFICER', "
            + "'INVENTORY_MANAGER', 'CUSTOMER_RELATIONS_OFFICER'";
    // Can create/change shifts: the system admin for everyone, the service center
    // manager for technicians, the fuel supervisor for fuel attendants.
    private static final String MANAGERS = "'SUPER_ADMIN', 'SYSTEM_ADMIN', 'SERVICE_CENTER_MANAGER', 'FUEL_STATION_SUPERVISOR'";
    // Can read the roster: managers (their scope), finance for payroll, the owner.
    private static final String READERS = MANAGERS + ", 'ACCOUNTS_FINANCE_OFFICER', 'EXECUTIVE_OWNER'";

    @Autowired
    private RosterService rosterService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        }
    }

    private static LocalDate dateOr(String value, LocalDate fallback) {
        return value == null || value.isBlank() ? fallback : LocalDate.parse(value);
    }

    private static String field(Map<String, String> body, String key) {
        return body == null ? null : body.get(key);
    }

    // --- Reference data ---

    @GetMapping("/resources")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> resources() {
        return run(rosterService::resources);
    }

    @GetMapping("/directory")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> directory() {
        return run(rosterService::directory);
    }

    // --- Reading ---

    // Whole roster for a date range (defaults: 30 days back to 60 days ahead).
    @GetMapping
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> getShifts(@RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        return run(() -> rosterService.list(dateOr(from, LocalDate.now().minusDays(30)), dateOr(to, LocalDate.now().plusDays(60))));
    }

    @GetMapping("/my")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> myShifts(@RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        return run(() -> rosterService.myShifts(dateOr(from, LocalDate.now().minusDays(30)), dateOr(to, LocalDate.now().plusDays(60))));
    }

    @GetMapping("/date/{date}")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> getShiftsByDate(@PathVariable String date) {
        return run(() -> rosterService.list(LocalDate.parse(date), LocalDate.parse(date)));
    }

    // Kept for the technician dashboard: accepts a username or display name.
    @GetMapping("/staff/{staffName}")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> getShiftsByStaffName(@PathVariable String staffName) {
        return run(() -> rosterService.byStaff(staffName));
    }

    @GetMapping("/today")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> today() {
        return run(rosterService::today);
    }

    @GetMapping("/week")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> week(@RequestParam(required = false) String start) {
        return run(() -> rosterService.week(dateOr(start, LocalDate.now())));
    }

    // Actual worked hours for a month (payroll). Staff may read their own.
    @GetMapping("/hours")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> hours(@RequestParam String username, @RequestParam String month) {
        return run(() -> rosterService.hours(username, YearMonth.parse(month)));
    }

    // --- Scheduling ---

    @PostMapping("/assign")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> assignShift(@RequestBody ShiftRequest request) {
        return run(() -> rosterService.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> updateShift(@PathVariable Long id, @RequestBody ShiftRequest request) {
        return run(() -> rosterService.update(id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> deleteShift(@PathVariable Long id) {
        return run(() -> {
            rosterService.delete(id);
            return "Shift deleted successfully";
        });
    }

    @PostMapping("/copy-week")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> copyWeek(@RequestBody Map<String, String> body) {
        return run(() -> rosterService.copyWeek(LocalDate.parse(field(body, "fromWeek")), LocalDate.parse(field(body, "toWeek"))));
    }

    // --- Attendance (own shift) ---

    @PutMapping("/{id}/acknowledge")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> acknowledge(@PathVariable Long id) {
        return run(() -> rosterService.acknowledge(id));
    }

    @PutMapping("/{id}/clock-in")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> clockIn(@PathVariable Long id) {
        return run(() -> rosterService.clockIn(id));
    }

    @PutMapping("/{id}/clock-out")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> clockOut(@PathVariable Long id) {
        return run(() -> rosterService.clockOut(id));
    }

    // --- Attendance (manager) ---

    @PutMapping("/{id}/absent")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> markAbsent(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        return run(() -> rosterService.markAbsent(id, field(body, "reason")));
    }

    @PutMapping("/{id}/attendance")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> correctAttendance(@PathVariable Long id, @RequestBody AttendanceCorrection request) {
        return run(() -> rosterService.correctAttendance(id, request));
    }

    // --- Leave ---

    @PostMapping("/leave")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> requestLeave(@RequestBody LeaveRequest request) {
        return run(() -> rosterService.requestLeave(request));
    }

    @GetMapping("/leave/my")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> myLeave() {
        return run(rosterService::myLeave);
    }

    @GetMapping("/leave")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> leaveForReview() {
        return run(rosterService::leaveForReview);
    }

    @PutMapping("/leave/{id}/approve")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> approveLeave(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        return run(() -> rosterService.approveLeave(id, field(body, "note")));
    }

    @PutMapping("/leave/{id}/reject")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> rejectLeave(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        return run(() -> rosterService.rejectLeave(id, field(body, "note")));
    }

    @PutMapping("/leave/{id}/cancel")
    @PreAuthorize("hasAnyAuthority(" + STAFF + ")")
    public ResponseEntity<?> cancelLeave(@PathVariable Long id) {
        return run(() -> rosterService.cancelLeave(id));
    }
}
