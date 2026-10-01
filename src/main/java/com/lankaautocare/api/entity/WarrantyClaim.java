package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

// A customer's warranty claim on a part bought from us: the warranty is
// checked against the original invoice, the customer gets a replacement or a
// refund, and the defective unit goes back to the supplier as an RMA.
@Entity
@Data
@Table(name = "warranty_claim", indexes = @Index(columnList = "invoiceId"))
public class WarrantyClaim {

    public static final String REPLACEMENT = "REPLACEMENT";
    public static final String REFUND = "REFUND";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long claimId;

    // WC-2026-00004 (set right after the first save, from the id).
    @Column(unique = true, length = 20)
    private String claimNumber;

    // The bill the part was sold on.
    @Column(nullable = false)
    private Long invoiceId;

    @Column(nullable = false, length = 20)
    private String invoiceNumber;

    private String customerName;

    @Column(nullable = false)
    private String partCode;

    @Column(nullable = false)
    private String partName;

    @Column(nullable = false)
    private int quantity;

    // Warranty terms as they stood when the claim was made.
    @Column(nullable = false)
    private LocalDate purchaseDate;

    @Column(nullable = false)
    private int warrantyMonths;

    @Column(nullable = false)
    private LocalDate expiresOn;

    @Column(nullable = false, length = 500)
    private String defect;

    // REPLACEMENT (new unit from stock) or REFUND (money back).
    @Column(nullable = false, length = 20)
    private String resolution;

    @Column(precision = 12, scale = 2)
    private BigDecimal refundAmount;

    // The expense entry that recorded the refund paid out (EXP-...).
    @Column(length = 20)
    private String refundExpenseNumber;

    // The supplier return raised for the defective unit.
    private Long rmaId;
    private Long supplierId;
    private String supplierName;

    @Column(nullable = false)
    private String handledBy;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
