package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Data
@Table(name = "accounts_payable")
public class AccountsPayable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long invoiceId;

    @Column(nullable = false)
    private String supplierName;

    // The supplier company (Supplier.id). supplierName is kept as the
    // display label / historical snapshot; ownership and financial
    // reporting use this id. Null only for rows not yet backfilled
    // (see SupplierBackfill) or bills from non-registered payees.
    @Column(nullable = true)
    private Long supplierId;

    @Column(nullable = false)
    private String supplyCategory; // e.g., "FUEL", "SPARE_PARTS"

    @Column(nullable = false)
    private Double totalInvoiceAmount;

    @Column(nullable = false)
    private Double amountPaid;

    @Column(nullable = false)
    private String status; // "UNPAID", "PARTIAL", "PAID"

    @Column(nullable = false)
    private LocalDate dueDate;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "accounts_payable_history", joinColumns = @JoinColumn(name = "invoice_id"))
    private List<PaymentRecord> paymentHistory = new ArrayList<>();

    // This intercepts the save/update process to automatically do the math and set the status
    @PrePersist
    @PreUpdate
    protected void calculateStatus() {
        if (this.amountPaid == null) {
            this.amountPaid = 0.0;
        }

        if (this.amountPaid >= this.totalInvoiceAmount) {
            this.status = "PAID";
        } else if (this.amountPaid > 0) {
            this.status = "PARTIAL";
        } else {
            this.status = "UNPAID";
        }
    }

}