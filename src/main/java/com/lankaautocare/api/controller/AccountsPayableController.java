package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.AccountsPayable;
import com.lankaautocare.api.entity.PaymentRecord;
import com.lankaautocare.api.repository.AccountsPayableRepository;
import com.lankaautocare.api.service.SupplierService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/payables")
public class AccountsPayableController {

    @Autowired
    private AccountsPayableRepository accountsPayableRepository;

    @Autowired
    private com.lankaautocare.api.repository.FuelDeliveryRepository fuelDeliveryRepository;

    private static final double MAX_BILL = 100_000_000;

    @Autowired
    private SupplierService supplierService;

    @PostMapping("/add")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
    public ResponseEntity<?> addInvoice(@RequestBody AccountsPayable invoice) {
        // A new bill starts unpaid: payments are only ever recorded through
        // /pay, which keeps the payment history (who paid what, when).
        String payee = invoice.getSupplierName() == null ? "" : invoice.getSupplierName().trim();
        if (invoice.getSupplierId() == null && (payee.length() < 2 || payee.length() > 120))
            return ResponseEntity.badRequest().body("Enter who the bill is from (2 to 120 characters).");
        if (invoice.getTotalInvoiceAmount() == null || !Double.isFinite(invoice.getTotalInvoiceAmount()) || invoice.getTotalInvoiceAmount() <= 0)
            return ResponseEntity.badRequest().body("Enter the bill amount (greater than Rs. 0).");
        if (invoice.getTotalInvoiceAmount() > MAX_BILL)
            return ResponseEntity.badRequest().body("That amount is too large for one bill. Check the figure.");
        if (invoice.getDueDate() != null && invoice.getDueDate().isBefore(java.time.LocalDate.now().minusYears(1)))
            return ResponseEntity.badRequest().body("The due date is more than a year in the past. Check the date.");
        if (invoice.getSupplyCategory() == null || invoice.getSupplyCategory().isBlank()) invoice.setSupplyCategory("OTHER");
        invoice.setSupplierName(payee);
        // Rounded to the cent; the column holds a Double.
        invoice.setTotalInvoiceAmount(Math.round(invoice.getTotalInvoiceAmount() * 100.0) / 100.0);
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
        // Bills not from a registered supplier (utilities etc.) default to 30 days.
        if (invoice.getDueDate() == null) invoice.setDueDate(java.time.LocalDate.now().plusDays(30));
        AccountsPayable savedInvoice = accountsPayableRepository.save(invoice);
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
        if (paymentAmount == null || !Double.isFinite(paymentAmount) || paymentAmount < 0.01) {
            return ResponseEntity.badRequest().body("Payment amount must be at least Rs. 0.01.");
        }
        paymentAmount = Math.round(paymentAmount * 100.0) / 100.0;   // cents

        // Locked so two payments at once can't both pass the balance check.
        Optional< AccountsPayable > invoiceOpt = accountsPayableRepository.findByIdForUpdate(invoiceId);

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

            // Any payment at all (not only a full one): deleting the bill would delete those
            // payments too, and the money already paid would vanish from the books.
            if (!invoice.getPaymentHistory().isEmpty()) {
                return ResponseEntity.status(409).body(
                        "Payments have already been made on this bill, so it can't be removed - that would erase them from the books. " +
                                "If it was raised in error, record a supplier credit instead."
                );
            }
            if (fuelDeliveryRepository.existsByPayableId(id)) {
                return ResponseEntity.status(409).body("This bill was raised when a fuel delivery was received, so it can't be removed on its own.");
            }

            accountsPayableRepository.deleteById(id);
            return ResponseEntity.ok().body("Invoice successfully voided and removed from ledger.");
        }
        return ResponseEntity.badRequest().body("Error: Invoice not found.");
    }
}