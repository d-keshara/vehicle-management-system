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
@CrossOrigin(origins = "*")
public class ComplaintController {

    @Autowired
    private ComplaintRepository complaintRepository;

    @Autowired
    private CustomerProfileRepository customerProfileRepository;

    // UPDATED: Submit a complaint linked to a specific customer ID
    @PostMapping("/submit/{customerId}")
    public ResponseEntity<?> submitComplaint(@PathVariable Long customerId, @RequestBody Complaint complaint) {
        Optional<CustomerProfile> customerOpt = customerProfileRepository.findById(customerId);

        if (!customerOpt.isPresent()) {
            return ResponseEntity.badRequest().body("Error: Customer not found.");
        }

        // Link the customer to the complaint before saving
        complaint.setCustomer(customerOpt.get());
        return ResponseEntity.ok(complaintRepository.save(complaint));
    }

    @GetMapping("/unresolved")
    public ResponseEntity<List<Complaint>> getUnresolvedComplaints() {
        return ResponseEntity.ok(complaintRepository.findByStatusNot("RESOLVED"));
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
}