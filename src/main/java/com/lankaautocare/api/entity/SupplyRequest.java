package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "supply_request")
public class SupplyRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String supplierName;

    // The supplier company (Supplier.id). supplierName is kept as the
    // display label / historical snapshot; ownership and financial
    // reporting use this id. Null only for rows not yet backfilled
    // (see SupplierBackfill) or bills from non-registered payees.
    @Column(nullable = true)
    private Long supplierId;

    @Column(nullable = false)
    private String partCode;

    @Column(nullable = false)
    private String partName;

    @Column(nullable = false)
    private String category;

    @Column(nullable = false)
    private Integer quantityRequested;

    @Column(nullable = false)
    private Double agreedUnitPrice;

    @Column(nullable = false)
    private Double totalExpectedValue;

    @Column(nullable = false)
    private String status; // PENDING_DISPATCH, DISPATCHED, RECEIVED, CANCELLED

    @Column(nullable = false)
    private LocalDateTime orderDate;

    @PrePersist
    protected void onCreate() {
        this.orderDate = LocalDateTime.now();
        if (this.status == null) {
            this.status = "PENDING_DISPATCH";
        }
    }
}