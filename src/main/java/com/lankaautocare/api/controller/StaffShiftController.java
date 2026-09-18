package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.StaffShift;
import com.lankaautocare.api.repository.StaffShiftRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/roster")
@CrossOrigin(origins = "http://localhost:3000") // Locked to your Next.js frontend
public class StaffShiftController {

    @Autowired
    private StaffShiftRepository staffShiftRepository;

    // --- ADDED: Fetch all scheduled shifts for the main dashboard table ---
    @GetMapping
    public ResponseEntity<List<StaffShift>> getAllShifts() {
        return ResponseEntity.ok(staffShiftRepository.findAll());
    }

    // Manager assigns a new shift
    @PostMapping("/assign")
    public ResponseEntity<StaffShift> assignShift(@RequestBody StaffShift shift) {
        return ResponseEntity.ok(staffShiftRepository.save(shift));
    }

    // View who is working on a specific date (Format: YYYY-MM-DD)
    @GetMapping("/date/{date}")
    public ResponseEntity<List<StaffShift>> getShiftsByDate(@PathVariable String date) {
        LocalDate shiftDate = LocalDate.parse(date);
        return ResponseEntity.ok(staffShiftRepository.findByShiftDate(shiftDate));
    }

    // View a specific staff member's schedule
    @GetMapping("/staff/{staffName}")
    public ResponseEntity<List<StaffShift>> getShiftsByStaffName(@PathVariable String staffName) {
        return ResponseEntity.ok(staffShiftRepository.findByStaffName(staffName));
    }
    // UPDATE: Modify an existing shift (Admin only)
    @PutMapping("/{id}")
    public ResponseEntity<?> updateShift(@PathVariable Long id, @RequestBody StaffShift updatedShift) {
        return staffShiftRepository.findById(id).map(shift -> {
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
    public ResponseEntity<?> deleteShift(@PathVariable Long id) {
        if (staffShiftRepository.existsById(id)) {
            staffShiftRepository.deleteById(id);
            return ResponseEntity.ok().body("Shift deleted successfully");
        }
        return ResponseEntity.badRequest().body("Shift not found");
    }
}