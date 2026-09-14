package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "fuel_sale")
public class FuelSale {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long saleID;

    @Column(nullable = false)
    private String fuelType; // e.g., Petrol 92, Super Diesel

    @Column(nullable = false)
    private Integer pumpNumber;

    @Column(nullable = false)
    private BigDecimal quantityLiters;

    @Column(nullable = false)
    private BigDecimal totalAmount;

    private LocalDateTime transactionTime;

    @PrePersist
    protected void onCreate() {
        transactionTime = LocalDateTime.now();
    }
}