package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.Complaint;
import com.lankaautocare.api.entity.CustomerProfile;
import com.lankaautocare.api.repository.ComplaintRepository;
import com.lankaautocare.api.repository.CustomerProfileRepository;
import com.lankaautocare.api.service.AuditLogService;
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

    @Autowired
    private AuditLogService auditLogService;

    // --- HELPER METHOD TO EXTRACT CUSTOMER NAME ---
    private String getCustomerNameForAudit(Complaint complaint) {
        if (complaint.getCustomer() != null && complaint.getCustomer().getName() != null) {
            return complaint.getCustomer().getName();
        }
        return "Unknown Customer";
    }

    @PostMapping("/submit/{customerId}")
    public ResponseEntity<?> submitComplaint(@PathVariable Long customerId, @RequestBody Complaint complaint) {
        Optional<CustomerProfile> customerOpt = customerProfileRepository.findById(customerId);
        if (!customerOpt.isPresent()) {
            return ResponseEntity.badRequest().body("Error: Customer not found.");
        }
        complaint.setCustomer(customerOpt.get());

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
                    complaint.setStatus("OPEN");
                    break;
            }
        }

        Complaint saved = complaintRepository.save(complaint);

        // AUDIT: Show Customer Name
        String customerName = getCustomerNameForAudit(saved);
        auditLogService.logAction("TICKET_SUBMITTED", "New ticket submitted for: " + customerName + " (Category: " + saved.getCategory() + ")");

        return ResponseEntity.ok(saved);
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

            // AUDIT: Show Customer Name
            String customerName = getCustomerNameForAudit(complaint);
            auditLogService.logAction("TICKET_ASSIGNED", "Ticket for " + customerName + " assigned to: " + staffName);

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

            // AUDIT: Show Customer Name
            String customerName = getCustomerNameForAudit(complaint);
            auditLogService.logAction("TICKET_RESOLVED", "Ticket resolved for: " + customerName);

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
        Optional<Complaint> complaintOpt = complaintRepository.findById(ticketId);

        if (complaintOpt.isPresent()) {
            Complaint complaint = complaintOpt.get();
            String customerName = getCustomerNameForAudit(complaint);

            complaintRepository.deleteById(ticketId);

            // AUDIT: Show Customer Name
            auditLogService.logAction("TICKET_DELETED", "Deleted support ticket belonging to: " + customerName);

            return ResponseEntity.ok().body("Ticket deleted successfully.");
        }

        return ResponseEntity.badRequest().body("Ticket not found.");
    }
}