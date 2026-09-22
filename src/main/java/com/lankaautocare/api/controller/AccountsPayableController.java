package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.AccountsPayable;
import com.lankaautocare.api.entity.DebtLedger;
import com.lankaautocare.api.repository.AccountsPayableRepository;
import com.lankaautocare.api.repository.DebtLedgerRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;


@RestController
@RequestMapping("/api/payables")
@CrossOrigin(origins = "http://localhost:3000")
public class AccountsPayableController {

    @Autowired
    private AccountsPayableRepository accountsPayableRepository;

    @Autowired
    private DebtLedgerRepository debtLedgerRepository;

    @PostMapping("/add")
    public ResponseEntity<AccountsPayable> addInvoice(@RequestBody AccountsPayable invoice) {
        if (invoice.getStatus() == null) {
            invoice.setStatus("UNPAID");
        }
        AccountsPayable savedInvoice = accountsPayableRepository.save(invoice);
        syncDebtLedgerOnNewInvoice(savedInvoice);
        return ResponseEntity.ok(savedInvoice);
    }

    @GetMapping("/outstanding")
    public ResponseEntity<List<AccountsPayable>> getOutstandingInvoices() {
        return ResponseEntity.ok(accountsPayableRepository.findByStatusNot("PAID"));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateInvoiceStatus(@PathVariable Long id, @RequestBody AccountsPayable updatedData) {
        Optional<AccountsPayable> invoiceOpt = accountsPayableRepository.findById(id);

        if (invoiceOpt.isPresent()) {
            AccountsPayable invoice = invoiceOpt.get();
            invoice.setStatus(updatedData.getStatus());
            return ResponseEntity.ok(accountsPayableRepository.save(invoice));
        }

        return ResponseEntity.badRequest().body("Invoice not found in the ledger.");
    }

    @PutMapping("/{invoiceId}/pay")
    public ResponseEntity<?> makePayment(@PathVariable Long invoiceId, @RequestParam Double paymentAmount) {
        if (paymentAmount <= 0) return ResponseEntity.badRequest().body("Payment amount must be greater than zero.");

        Optional<AccountsPayable> invoiceOpt = accountsPayableRepository.findById(invoiceId);

        if (invoiceOpt.isPresent()) {
            AccountsPayable invoice = invoiceOpt.get();
            double remainingBalance = invoice.getTotalInvoiceAmount() - invoice.getAmountPaid();

            if (paymentAmount > remainingBalance) return ResponseEntity.badRequest().body("Payment exceeds the remaining balance.");

            invoice.setAmountPaid(invoice.getAmountPaid() + paymentAmount);

            // --- NEW: RECORD THE EXACT INSTALLMENT ---
            com.lankaautocare.api.entity.PaymentRecord record = new com.lankaautocare.api.entity.PaymentRecord();
            record.setAmountPaid(paymentAmount);
            record.setPaymentDate(LocalDateTime.now());
            org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            record.setProcessedBy((auth != null) ? auth.getName() : "System");

            invoice.getPaymentHistory().add(record);

            AccountsPayable updatedInvoice = accountsPayableRepository.save(invoice);
            syncDebtLedgerOnPayment(invoice.getSupplierName(), paymentAmount);

            return ResponseEntity.ok(updatedInvoice);
        }
        return ResponseEntity.badRequest().body("Invoice not found.");
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> voidInvoice(@PathVariable Long id) {
        Optional<AccountsPayable> invoiceOpt = accountsPayableRepository.findById(id);

        if (invoiceOpt.isPresent()) {
            AccountsPayable invoice = invoiceOpt.get();
            double remainingBalance = invoice.getTotalInvoiceAmount() - invoice.getAmountPaid();

            if (remainingBalance > 0) {
                syncDebtLedgerOnPayment(invoice.getSupplierName(), remainingBalance);
            }

            accountsPayableRepository.deleteById(id);
            return ResponseEntity.ok().body("Invoice successfully voided and removed from ledger.");
        }
        return ResponseEntity.badRequest().body("Error: Invoice not found.");
    }

    // --- OPTIMIZED SYNCHRONIZATION HELPERS ---

    private void syncDebtLedgerOnNewInvoice(AccountsPayable invoice) {
        DebtLedger supplierLedger = debtLedgerRepository.findBySupplierID(invoice.getSupplierName())
                .orElse(new DebtLedger());

        if (supplierLedger.getDebtID() == null) {
            supplierLedger.setSupplierID(invoice.getSupplierName());
            supplierLedger.setTotalAmount(BigDecimal.ZERO);
            supplierLedger.setBalance(BigDecimal.ZERO);
            supplierLedger.setDueDate(LocalDateTime.now().plusDays(30));
        }

        BigDecimal invoiceAmt = BigDecimal.valueOf(invoice.getTotalInvoiceAmount());
        supplierLedger.setTotalAmount(supplierLedger.getTotalAmount().add(invoiceAmt));
        supplierLedger.setBalance(supplierLedger.getBalance().add(invoiceAmt));

        debtLedgerRepository.save(supplierLedger);
    }

    private void syncDebtLedgerOnPayment(String supplierName, Double paymentAmount) {
        debtLedgerRepository.findBySupplierID(supplierName).ifPresent(ledger -> {
            BigDecimal payment = BigDecimal.valueOf(paymentAmount);
            BigDecimal newBalance = ledger.getBalance().subtract(payment);

            // ENTERPRISE DB CLEANUP: Delete the master ledger row if the debt is completely settled or reversed
            if (newBalance.compareTo(BigDecimal.ZERO) <= 0) {
                debtLedgerRepository.delete(ledger);
            } else {
                ledger.setBalance(newBalance);
                debtLedgerRepository.save(ledger);
            }
        });
    }
}