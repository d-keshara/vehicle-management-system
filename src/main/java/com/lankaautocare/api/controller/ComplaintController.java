package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.Complaint;
import com.lankaautocare.api.repository.ComplaintRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/complaints")
@CrossOrigin(origins = "*")
public class ComplaintController {

    @Autowired
    private ComplaintRepository complaintRepository;

    // Customer logs a new complaint
    @PostMapping("/submit")
    public ResponseEntity<Complaint> submitComplaint(@RequestBody Complaint complaint) {
        return ResponseEntity.ok(complaintRepository.save(complaint));
    }

    // Staff views all unresolved complaints
    @GetMapping("/unresolved")
    public ResponseEntity<List<Complaint>> getUnresolvedComplaints() {
        return ResponseEntity.ok(complaintRepository.findByStatusNot("RESOLVED"));
    }

    // Manager assigns a staff member and updates status
    @PutMapping("/{ticketId}/assign")
    public ResponseEntity<?> assignTicket(@PathVariable Long ticketId, @RequestParam String staffName) {
        Optional<Complaint> complaintOpt = complaintRepository.findById(ticketId);
        if (complaintOpt.isPresent()) {
            Complaint complaint = complaintOpt.get();
            complaint.setAssignedStaff(staffName);
            complaint.setStatus("IN_PROGRESS");
            return ResponseEntity.ok(complaintRepository.save(complaint));
        }
        return ResponseEntity.badRequest().body("Ticket not found.");
    }

    // Staff marks the ticket as resolved
    @PutMapping("/{ticketId}/resolve")
    public ResponseEntity<?> resolveTicket(@PathVariable Long ticketId) {
        Optional<Complaint> complaintOpt = complaintRepository.findById(ticketId);
        if (complaintOpt.isPresent()) {
            Complaint complaint = complaintOpt.get();
            complaint.setStatus("RESOLVED");
            return ResponseEntity.ok(complaintRepository.save(complaint));
        }
        return ResponseEntity.badRequest().body("Ticket not found.");
    }
}