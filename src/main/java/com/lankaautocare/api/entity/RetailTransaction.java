package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "retail_transaction")
public class RetailTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long transactionId;

    @Column(nullable = true)
    private String customerName; // Optional for walk-ins

    @Column(nullable = false, columnDefinition = "TEXT")
    private String itemsSummary;

    // --- STRICT FINANCIAL COLUMNS ---
    @Column(nullable = false)
    private Double subTotal = 0.0;

    @Column(nullable = false)
    private Double discountAmount = 0.0;

    @Column(nullable = false)
    private Double taxAmount = 0.0;

    @Column(nullable = false)
    private Double netTotal = 0.0;

    @Column(nullable = false)
    private Double totalRevenue = 0.0; // Kept for backward compatibility with frontend charts

    @Column(nullable = false, updatable = false)
    private LocalDateTime transactionDate;

    @PrePersist
    protected void onCreate() {
        this.transactionDate = LocalDateTime.now();
    }
}