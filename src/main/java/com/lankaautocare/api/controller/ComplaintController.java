package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.Complaint;
import com.lankaautocare.api.service.ComplaintService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/api/complaints")
public class ComplaintController {

    // Staff who work the ticket queue: the CRO desk plus the departments that
    // tickets are auto-routed to (FUEL, FINANCE, SERVICE, WEB). Which tickets each
    // of them may see or act on is enforced in ComplaintService.
    private static final String HANDLERS =
            "'CUSTOMER_RELATIONS_OFFICER', 'FUEL_STATION_SUPERVISOR', 'ACCOUNTS_FINANCE_OFFICER', " +
            "'SERVICE_CENTER_MANAGER', 'SYSTEM_ADMIN', 'SUPER_ADMIN'";

    @Autowired
    private ComplaintService complaintService;

    // Service errors carry their HTTP status and a message the UI can show as-is.
    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        }
    }

    private static String field(Map<String, String> body, String key) {
        return body == null ? null : body.get(key);
    }

    @PostMapping("/submit/{customerId}")
    @PreAuthorize("hasAnyAuthority('CUSTOMER', " + HANDLERS + ")")
    public ResponseEntity<?> submitComplaint(@PathVariable Long customerId, @RequestBody Complaint complaint) {
        return run(() -> complaintService.submit(customerId, complaint));
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('EXECUTIVE_OWNER', " + HANDLERS + ")")
    public ResponseEntity<?> getComplaints() {
        return run(complaintService::listForCurrentUser);
    }

    // AI suggestions for the tickets this user can see. Never sent to customers.
    @GetMapping("/suggestions")
    @PreAuthorize("hasAnyAuthority('EXECUTIVE_OWNER', " + HANDLERS + ")")
    public ResponseEntity<?> getSuggestions() {
        return run(complaintService::suggestionsForCurrentUser);
    }

    @PostMapping("/{ticketId}/suggestion")
    @PreAuthorize("hasAnyAuthority(" + HANDLERS + ")")
    public ResponseEntity<?> requestSuggestion(@PathVariable Long ticketId) {
        return run(() -> complaintService.requestSuggestion(ticketId));
    }

    @GetMapping("/my")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> getMyComplaints() {
        return run(complaintService::myTickets);
    }

    @GetMapping("/{ticketId}/events")
    @PreAuthorize("hasAnyAuthority('CUSTOMER', 'EXECUTIVE_OWNER', " + HANDLERS + ")")
    public ResponseEntity<?> getTimeline(@PathVariable Long ticketId) {
        return run(() -> complaintService.timeline(ticketId));
    }

    @GetMapping("/report")
    @PreAuthorize("hasAnyAuthority('CUSTOMER_RELATIONS_OFFICER', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> getReport(@RequestParam(defaultValue = "30") int days) {
        return run(() -> complaintService.report(days));
    }

    @PutMapping("/{ticketId}/assign")
    @PreAuthorize("hasAnyAuthority(" + HANDLERS + ")")
    public ResponseEntity<?> assignTicket(@PathVariable Long ticketId, @RequestParam String staffName) {
        return run(() -> complaintService.assign(ticketId, staffName));
    }

    @PutMapping("/{ticketId}/priority")
    @PreAuthorize("hasAnyAuthority(" + HANDLERS + ")")
    public ResponseEntity<?> changePriority(@PathVariable Long ticketId, @RequestParam String value) {
        return run(() -> complaintService.changePriority(ticketId, value));
    }

    @PutMapping("/{ticketId}/resolve")
    @PreAuthorize("hasAnyAuthority(" + HANDLERS + ")")
    public ResponseEntity<?> resolveTicket(@PathVariable Long ticketId, @RequestBody(required = false) Map<String, String> body) {
        return run(() -> complaintService.resolve(ticketId, field(body, "note")));
    }

    @PutMapping("/{ticketId}/reopen")
    @PreAuthorize("hasAnyAuthority(" + HANDLERS + ")")
    public ResponseEntity<?> reopenTicket(@PathVariable Long ticketId, @RequestBody(required = false) Map<String, String> body) {
        return run(() -> complaintService.reopen(ticketId, field(body, "reason")));
    }

    @DeleteMapping("/{ticketId}")
    @PreAuthorize("hasAnyAuthority('CUSTOMER_RELATIONS_OFFICER', 'SYSTEM_ADMIN', 'SUPER_ADMIN')")
    public ResponseEntity<?> deleteTicket(@PathVariable Long ticketId) {
        return run(() -> {
            complaintService.delete(ticketId);
            return "Ticket deleted successfully.";
        });
    }
}
