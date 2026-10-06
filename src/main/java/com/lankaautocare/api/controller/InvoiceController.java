package com.lankaautocare.api.controller;

import com.lankaautocare.api.config.ApiExceptionHandler;
import com.lankaautocare.api.service.InvoiceService;
import com.lankaautocare.api.service.InvoiceService.PaymentRequest;
import com.lankaautocare.api.service.ReceivablesService;
import com.lankaautocare.api.service.ReceivablesService.PlanRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.function.Supplier;

// Customer billing. Who may see or pay which invoice is enforced in InvoiceService
// (finance collects; a customer sees and pays only their own bills).
@RestController
@RequestMapping("/api/invoices")
public class InvoiceController {

    private static final String BILLING_STAFF = "'ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER', "
            + "'SERVICE_CENTER_MANAGER', 'INVENTORY_MANAGER', 'CUSTOMER_RELATIONS_OFFICER'";

    @Autowired
    private InvoiceService invoiceService;

    @Autowired
    private ReceivablesService receivablesService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        } catch (RuntimeException e) {
            return ApiExceptionHandler.toResponse(e);
        }
    }

    @GetMapping("/outstanding")
    @PreAuthorize("hasAnyAuthority(" + BILLING_STAFF + ")")
    public ResponseEntity<?> outstanding() {
        return run(invoiceService::outstanding);
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority(" + BILLING_STAFF + ")")
    public ResponseEntity<?> recent() {
        return run(invoiceService::recent);
    }

    @GetMapping("/day-summary")
    @PreAuthorize("hasAnyAuthority(" + BILLING_STAFF + ")")
    public ResponseEntity<?> daySummary(@RequestParam(required = false) String date) {
        return run(() -> invoiceService.daySummary(date == null || date.isBlank() ? LocalDate.now() : LocalDate.parse(date)));
    }

    // Accounts receivable: unpaid invoices by age, with repayment plans.
    @GetMapping("/receivables")
    @PreAuthorize("hasAnyAuthority(" + BILLING_STAFF + ")")
    public ResponseEntity<?> receivables() {
        return run(receivablesService::receivables);
    }

    @PutMapping("/{id}/plan")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> setPlan(@PathVariable Long id, @RequestBody PlanRequest request) {
        return run(() -> receivablesService.setPlan(id, request));
    }

    // Name / phone of a walk-in customer on their bill.
    @PutMapping("/{id}/customer")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> setCustomer(@PathVariable Long id, @RequestBody InvoiceService.CustomerDetails request) {
        return run(() -> invoiceService.setWalkInCustomer(id, request));
    }

    @DeleteMapping("/{id}/plan")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> removePlan(@PathVariable Long id) {
        return run(() -> {
            receivablesService.removePlan(id);
            return "Repayment plan removed.";
        });
    }

    @GetMapping("/my")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> myInvoices() {
        return run(invoiceService::myInvoices);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('CUSTOMER', " + BILLING_STAFF + ")")
    public ResponseEntity<?> detail(@PathVariable Long id) {
        return run(() -> invoiceService.detail(id));
    }

    @PostMapping("/{id}/payments")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> recordPayment(@PathVariable Long id, @RequestBody PaymentRequest request) {
        return run(() -> invoiceService.recordPayment(id, request));
    }

    @GetMapping("/{id}/receipt")
    @PreAuthorize("hasAnyAuthority('CUSTOMER', " + BILLING_STAFF + ")")
    public ResponseEntity<?> receipt(@PathVariable Long id) {
        try {
            byte[] pdf = invoiceService.receiptPdf(id);
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"receipt-" + id + ".pdf\"")
                    .body(pdf);
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        }
    }
}
