package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

// A day-to-day running cost paid on the spot (utilities, cleaning, courier,
// staff tea...). Supplier bills paid later belong in AccountsPayable instead.
// Expenses are never deleted: a wrong entry is voided with a reason so the
// books keep a trail.
@Entity
@Data
@Table(name = "expense", indexes = @Index(columnList = "expenseDate"))
public class Expense {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long expenseId;

    @Version
    @Column(nullable = false, columnDefinition = "BIGINT NOT NULL DEFAULT 0")
    private long version;

    // EXP-2026-00007 (set right after the first save, from the id).
    @Column(unique = true, length = 20)
    private String expenseNumber;

    @Column(nullable = false)
    private LocalDate expenseDate;

    @Column(nullable = false, length = 30)
    private String category;

    @Column(nullable = false, length = 200)
    private String description;

    // Who was paid.
    @Column(length = 120)
    private String payee;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    // CASH (out of the drawer), CARD or BANK_TRANSFER.
    @Column(nullable = false, length = 20)
    private String paymentMethod;

    // Bill / voucher number or bank transfer reference.
    @Column(length = 60)
    private String reference;

    @Column(nullable = false)
    private String recordedBy;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false, columnDefinition = "BIT NOT NULL DEFAULT 0")
    private boolean voided;

    @Column(length = 200)
    private String voidReason;

    private String voidedBy;
    private LocalDateTime voidedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
