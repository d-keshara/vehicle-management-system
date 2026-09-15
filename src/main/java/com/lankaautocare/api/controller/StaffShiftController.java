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
@CrossOrigin(origins = "*")
public class StaffShiftController {

    @Autowired
    private StaffShiftRepository staffShiftRepository;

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
}