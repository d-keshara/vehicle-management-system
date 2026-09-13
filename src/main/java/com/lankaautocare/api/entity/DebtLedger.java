package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "debt_ledger")
public class DebtLedger {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long debtID;

    @Column(nullable = false)
    private String supplierID;

    @Column(nullable = false)
    private BigDecimal totalAmount;

    @Column(nullable = false)
    private BigDecimal balance;

    @Column(nullable = false)
    private LocalDateTime dueDate;

    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}