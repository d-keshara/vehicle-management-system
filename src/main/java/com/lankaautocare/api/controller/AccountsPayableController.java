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
@CrossOrigin(origins = "*")
public class AccountsPayableController {

    @Autowired
    private AccountsPayableRepository accountsPayableRepository;

    // Log a new invoice from a supplier
    @PostMapping("/add")
    public ResponseEntity<AccountsPayable> addInvoice(@RequestBody AccountsPayable invoice) {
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
        Optional<AccountsPayable> invoiceOpt = accountsPayableRepository.findById(invoiceId);

        if (invoiceOpt.isPresent()) {
            AccountsPayable invoice = invoiceOpt.get();
            // Add the new payment to the existing paid amount
            invoice.setAmountPaid(invoice.getAmountPaid() + paymentAmount);

            // Saving it will trigger the @PreUpdate to recalculate if it is now PAID
            return ResponseEntity.ok(accountsPayableRepository.save(invoice));
        }
        return ResponseEntity.badRequest().body("Invoice not found.");
    }
}