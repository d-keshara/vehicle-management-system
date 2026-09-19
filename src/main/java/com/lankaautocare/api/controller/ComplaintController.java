package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.Complaint;
import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.repository.ComplaintRepository;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/complaints")
@CrossOrigin(origins = "http://localhost:3000")
public class ComplaintController {

    @Autowired
    private ComplaintRepository complaintRepository;

    @Autowired
    private CustomerProfileRepository customerProfileRepository;

    @PostMapping("/submit/{customerId}")
    public ResponseEntity<?> submitComplaint(@PathVariable Long customerId, @RequestBody Complaint complaint) {
        Optional<CustomerProfile> customerOpt = customerProfileRepository.findById(customerId);
        if (!customerOpt.isPresent()) {
            return ResponseEntity.badRequest().body("Error: Customer not found.");
        }
        complaint.setCustomer(customerOpt.get());

        // --- ENTERPRISE AUTO-ROUTING ENGINE ---
        if (complaint.getCategory() != null) {
            switch (complaint.getCategory().toUpperCase()) {
                case "FUEL":
                    complaint.setAssignedStaff("Fuel Station Supervisor");
                    complaint.setStatus("IN_PROGRESS");
                    break;
                case "FINANCE":
                    complaint.setAssignedStaff("Accounts & Finance Officer");
                    complaint.setStatus("IN_PROGRESS");
                    break;
                case "SERVICE":
                    complaint.setAssignedStaff("Service Center Manager");
                    complaint.setStatus("IN_PROGRESS");
                    break;
                case "WEB":
                    complaint.setAssignedStaff("System Admin");
                    complaint.setStatus("IN_PROGRESS");
                    break;
                default:
                    // If category is GENERAL, it waits for the CRO to manually assign it
                    complaint.setStatus("OPEN");
                    break;
            }
        }

        return ResponseEntity.ok(complaintRepository.save(complaint));
    }

    @GetMapping
    public ResponseEntity<List<Complaint>> getAllComplaints() {
        return ResponseEntity.ok(complaintRepository.findAll());
    }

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

    @PutMapping("/{ticketId}/reopen")
    public ResponseEntity<?> reopenTicket(@PathVariable Long ticketId) {
        Optional<Complaint> complaintOpt = complaintRepository.findById(ticketId);
        if (complaintOpt.isPresent()) {
            Complaint complaint = complaintOpt.get();
            complaint.setStatus("OPEN");
            return ResponseEntity.ok(complaintRepository.save(complaint));
        }
        return ResponseEntity.badRequest().body("Ticket not found.");
    }

    @DeleteMapping("/{ticketId}")
    public ResponseEntity<?> deleteTicket(@PathVariable Long ticketId) {
        complaintRepository.deleteById(ticketId);
        return ResponseEntity.ok().body("Ticket deleted successfully.");
    }
}