package com.lankaautocare.api.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

// One payment against a customer invoice, with its own receipt number.
// Card details are never stored — only the brand, last 4 digits and the
// (simulated) gateway reference, per the proposal's PCI-DSS requirement.
@Entity
@Data
@Table(name = "invoice_payment", indexes = @Index(columnList = "paidAt"))
public class InvoicePayment {

    public static final String CASH = "CASH";
    public static final String CARD = "CARD";
    public static final String BANK_TRANSFER = "BANK_TRANSFER";
    public static final String ONLINE = "ONLINE";
    public static final String LOYALTY_POINTS = "LOYALTY_POINTS";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long paymentId;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invoice_id", nullable = false)
    private CustomerInvoice invoice;

    // RCT-2026-00031 (set right after the first save, from the id).
    @Column(unique = true, length = 20)
    private String receiptNumber;

    @Column(nullable = false, length = 20)
    private String method;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    // Cash only: what the customer handed over, and the change returned.
    @Column(precision = 12, scale = 2)
    private BigDecimal amountTendered;

    @Column(precision = 12, scale = 2)
    private BigDecimal changeGiven;

    // Card slip / bank transfer reference, or the gateway transaction id.
    @Column(length = 60)
    private String reference;

    @Column(length = 20)
    private String cardBrand;

    @Column(length = 4)
    private String cardLast4;

    // LOYALTY_POINTS only: points spent.
    private Integer pointsRedeemed;

    @Column(nullable = false)
    private String receivedBy;

    @Column(nullable = false, updatable = false)
    private LocalDateTime paidAt;

    @PrePersist
    protected void onCreate() {
        paidAt = LocalDateTime.now();
    }

    public Long getInvoiceId() {
        return invoice == null ? null : invoice.getInvoiceId();
    }
}
