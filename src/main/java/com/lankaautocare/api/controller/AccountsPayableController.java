package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.AccountsPayable;
import com.lankaautocare.api.repository.AccountsPayableRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/payables")
@CrossOrigin(origins = "http://localhost:3000") // Securely locked to your Next.js port
public class AccountsPayableController {

    @Autowired
    private AccountsPayableRepository accountsPayableRepository;

    // Log a new invoice from a supplier
    @PostMapping("/add")
    public ResponseEntity<AccountsPayable> addInvoice(@RequestBody AccountsPayable invoice) {
        // The @PrePersist in the entity will automatically handle amountPaid = 0.0 and status = "UNPAID"
        return ResponseEntity.ok(accountsPayableRepository.save(invoice));
    }

    // View all outstanding debts (UNPAID or PARTIAL)
    @GetMapping("/outstanding")
    public ResponseEntity<List<AccountsPayable>> getOutstandingInvoices() {
        return ResponseEntity.ok(accountsPayableRepository.findByStatusNot("PAID"));
    }

    // Make a payment against an invoice
    @PutMapping("/{invoiceId}/pay")
    public ResponseEntity<?> makePayment(@PathVariable Long invoiceId, @RequestParam Double paymentAmount) {

        // 1. DEFENSIVE CHECK: Prevent zero or negative payments
        if (paymentAmount <= 0) {
            return ResponseEntity.badRequest().body("Payment amount must be greater than zero.");
        }

        Optional<AccountsPayable> invoiceOpt = accountsPayableRepository.findById(invoiceId);

        if (invoiceOpt.isPresent()) {
            AccountsPayable invoice = invoiceOpt.get();

            // 2. DEFENSIVE CHECK: Prevent overpayment
            double remainingBalance = invoice.getTotalInvoiceAmount() - invoice.getAmountPaid();
            if (paymentAmount > remainingBalance) {
                return ResponseEntity.badRequest().body("Payment exceeds the remaining balance of Rs. " + remainingBalance);
            }

            // Add the new payment to the existing paid amount
            invoice.setAmountPaid(invoice.getAmountPaid() + paymentAmount);

            // Saving it will trigger the @PreUpdate to recalculate if it is now PAID
            return ResponseEntity.ok(accountsPayableRepository.save(invoice));
        }
        return ResponseEntity.badRequest().body("Invoice not found.");
    }

    // --- NEW: DELETE Endpoint to void an invoice ---
    @DeleteMapping("/{id}")
    public ResponseEntity<?> voidInvoice(@PathVariable Long id) {
        if (accountsPayableRepository.existsById(id)) {
            accountsPayableRepository.deleteById(id);
            return ResponseEntity.ok().body("Invoice successfully voided and removed from ledger.");
        }
        return ResponseEntity.badRequest().body("Error: Invoice not found with ID: " + id);
    }
}