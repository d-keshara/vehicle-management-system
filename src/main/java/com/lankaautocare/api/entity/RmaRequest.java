package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "rma_request")
public class RmaRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String partName;

    @Column(nullable = false)
    private String partCode;

    @Column(nullable = false)
    private Integer quantity;

    @Column(nullable = false, length = 500)
    private String reason;

    // NEW: Link to the specific supplier
    @Column(nullable = false)
    private String supplierName;

    // The supplier company (Supplier.id). supplierName is kept as the
    // display label / historical snapshot; ownership and financial
    // reporting use this id. Null only for rows not yet backfilled
    // (see SupplierBackfill) or bills from non-registered payees.
    @Column(nullable = true)
    private Long supplierId;

    // NEW: Financial tracking
    @Column(nullable = false)
    private Double totalValue;

    // Supplier Logistics Status: "PENDING", "APPROVED_REPLACEMENT", "APPROVED_REFUND", "REJECTED"
    @Column(nullable = false)
    private String status;

    // Accounts Financial Status: "UNSETTLED", "SETTLED"
    @Column(nullable = false)
    private String financialStatus;

    @Column(nullable = false)
    private LocalDateTime dateLogged;

    // When Finance settled the refund (the supplier's money came in). Null on
    // refunds settled before this was recorded; those count from dateLogged.
    private LocalDateTime settledAt;

    @PrePersist
    protected void onCreate() {
        this.dateLogged = LocalDateTime.now();
        if (this.status == null) this.status = "PENDING";
        if (this.financialStatus == null) this.financialStatus = "UNSETTLED";
    }
}