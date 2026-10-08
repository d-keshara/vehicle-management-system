package com.lankaautocare.api.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// Points ledger: every change to a customer's loyalty balance, so the CRO (and
// the customer) can see exactly where points came from.
@Entity
@Data
@Table(name = "loyalty_transaction", indexes = @Index(columnList = "bookingId"))
public class LoyaltyTransaction {

    public static final String EARNED = "EARNED";         // paid service bill
    public static final String ADJUSTMENT = "ADJUSTMENT"; // CRO goodwill bonus or correction
    public static final String REDEEMED = "REDEEMED";     // spent against an invoice at payment
    public static final String FUEL_EARNED = "FUEL_EARNED";     // fuel bought with the rewards card
    public static final String FUEL_REVERSED = "FUEL_REVERSED"; // that fuel sale was voided

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long transactionId;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id", nullable = false)
    private CustomerProfile customer;

    @Column(nullable = false, length = 20)
    private String type;

    // Positive = credit, negative = debit.
    @Column(nullable = false)
    private int points;

    @Column(nullable = false)
    private int balanceAfter;

    // Set for EARNED entries; one award per booking.
    private Long bookingId;

    // Set for FUEL_EARNED / FUEL_REVERSED entries; one award per fuel sale.
    private Long fuelSaleId;

    @Column(length = 300)
    private String reason;

    @Column(nullable = false)
    private String performedBy;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }

    // Lets the membership page show who the entry belongs to without exposing
    // the whole profile on every row.
    public Long getCustomerId() {
        return customer == null ? null : customer.getCustomerID();
    }

    public String getCustomerName() {
        return customer == null ? null : customer.getName();
    }
}
