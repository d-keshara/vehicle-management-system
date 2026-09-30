package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.AccountsPayable;
import com.lankaautocare.api.entity.DebtLedger;
import com.lankaautocare.api.entity.PaymentRecord;
import com.lankaautocare.api.repository.AccountsPayableRepository;
import com.lankaautocare.api.repository.DebtLedgerRepository;
import com.lankaautocare.api.service.SupplierService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/payables")
@CrossOrigin(origins = "*")
public class AccountsPayableController {

    @Autowired
    private AccountsPayableRepository accountsPayableRepository;

    @Autowired
    private DebtLedgerRepository debtLedgerRepository;

    @Autowired
    private SupplierService supplierService;

    @PostMapping("/add")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> addInvoice(@RequestBody AccountsPayable invoice) {
        // A new bill starts unpaid: payments are only ever recorded through
        // /pay, which keeps the payment history (who paid what, when).
        invoice.setInvoiceId(null);
        invoice.setAmountPaid(0.0);
        invoice.setPaymentHistory(new java.util.ArrayList<>());
        invoice.setStatus("UNPAID");

        // Link the bill to the supplier master: by id if the client sent one,
        // otherwise by an exact company-name match. Bills from payees that
        // aren't registered suppliers (utilities etc.) stay unlinked.
        try {
            if (invoice.getSupplierId() != null) {
                var supplier = supplierService.require(invoice.getSupplierId());
                invoice.setSupplierName(supplier.getCompanyName());
                if (invoice.getDueDate() == null) invoice.setDueDate(supplierService.dueDateFor(supplier));
            } else {
                supplierService.findByName(invoice.getSupplierName()).ifPresent(s -> invoice.setSupplierId(s.getId()));
            }
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
        AccountsPayable savedInvoice = accountsPayableRepository.save(invoice);
        syncDebtLedgerOnNewInvoice(savedInvoice);
        return ResponseEntity.ok(savedInvoice);
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity< List< AccountsPayable > > getAllPayables() {
        return ResponseEntity.ok(accountsPayableRepository.findAll());
    }

    @GetMapping("/outstanding")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity< List< AccountsPayable > > getOutstandingInvoices() {
        return ResponseEntity.ok(accountsPayableRepository.findByStatusNot("PAID"));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity updateInvoiceStatus(@PathVariable Long id, @RequestBody AccountsPayable updatedData) {
        Optional< AccountsPayable > invoiceOpt = accountsPayableRepository.findById(id);

        if (invoiceOpt.isPresent()) {
            AccountsPayable invoice = invoiceOpt.get();
            invoice.setStatus(updatedData.getStatus());
            return ResponseEntity.ok(accountsPayableRepository.save(invoice));
        }

        return ResponseEntity.badRequest().body("Invoice not found in the ledger.");
    }

    @Transactional
    @PutMapping("/{invoiceId}/pay")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity makePayment(@PathVariable Long invoiceId, @RequestParam Double paymentAmount) {
        if (paymentAmount == null || paymentAmount <= 0) {
            return ResponseEntity.badRequest().body("Payment amount must be greater than zero.");
        }

        Optional< AccountsPayable > invoiceOpt = accountsPayableRepository.findById(invoiceId);

        if (invoiceOpt.isPresent()) {
            AccountsPayable invoice = invoiceOpt.get();
            double remainingBalance = invoice.getTotalInvoiceAmount() - invoice.getAmountPaid();

            if (paymentAmount > remainingBalance + 0.005) {
                return ResponseEntity.badRequest().body("Payment exceeds the remaining balance.");
            }

            invoice.setAmountPaid(invoice.getAmountPaid() + paymentAmount);

            PaymentRecord record = new PaymentRecord();
            record.setAmountPaid(paymentAmount);
            record.setPaymentDate(LocalDateTime.now());
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            record.setProcessedBy((auth != null) ? auth.getName() : "System");

            invoice.getPaymentHistory().add(record);

            AccountsPayable updatedInvoice = accountsPayableRepository.save(invoice);
            syncDebtLedgerOnPayment(invoice.getSupplierName(), paymentAmount);

            return ResponseEntity.ok(updatedInvoice);
        }
        return ResponseEntity.badRequest().body("Invoice not found.");
    }

    @Transactional
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity voidInvoice(@PathVariable Long id) {
        Optional< AccountsPayable > invoiceOpt = accountsPayableRepository.findById(id);

        if (invoiceOpt.isPresent()) {
            AccountsPayable invoice = invoiceOpt.get();
            double remainingBalance = invoice.getTotalInvoiceAmount() - invoice.getAmountPaid();

            if (remainingBalance <= 0.005 && !invoice.getPaymentHistory().isEmpty()) {
                return ResponseEntity.status(409).body(
                        "This invoice is fully paid and has payment history — it can't be voided to preserve the audit trail. " +
                                "Reverse it with a credit note instead if it was issued in error."
                );
            }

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