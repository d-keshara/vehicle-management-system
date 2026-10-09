package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "customer_invoice", uniqueConstraints = @UniqueConstraint(columnNames = {"sourceType", "sourceId"}))
public class CustomerInvoice {

    public static final String SERVICE_JOB = "SERVICE_JOB";
    public static final String POS_SALE = "POS_SALE";

    public static final String UNPAID = "UNPAID";
    public static final String PARTIALLY_PAID = "PARTIALLY_PAID";
    public static final String PAID = "PAID";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long invoiceId;

    @Version
    @Column(nullable = false, columnDefinition = "BIGINT NOT NULL DEFAULT 0")
    private long version;

    @Column(unique = true, length = 20)
    private String invoiceNumber;

    @Column(nullable = false, length = 20)
    private String sourceType;

    @Column(nullable = false)
    private Long sourceId;

    private String customerUsername;
    private String customerName;
    private String customerEmail;
    private String customerPhone;
    private String vehicleRegNo;

    @Column(length = 200)
    private String description;

    // Itemised lines as printed on the receipt.
    @Column(columnDefinition = "TEXT")
    private String lineSummary;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal subTotal;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal discountAmount;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal taxAmount;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amountPaid;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal balanceDue;

    @Column(nullable = false, length = 20)
    private String status = UNPAID;

    @Column(nullable = false, updatable = false)
    private LocalDateTime issuedAt;

    private LocalDateTime paidAt;

    @Column(length = 120)
    private String paidVia;

    @PrePersist
    protected void onCreate() {
        issuedAt = LocalDateTime.now();
    }
}
