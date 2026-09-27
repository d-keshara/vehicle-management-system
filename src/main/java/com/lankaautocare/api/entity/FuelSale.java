package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "fuel_sale")
public class FuelSale {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long saleId;

    @Column(nullable = false)
    private String fuelType;

    @Column(name = "pump_number", nullable = false)
    private Integer pumpNumber;

    @Column(nullable = false)
    private Double litersPumped;

    @Column(nullable = false)
    private Double totalCost;

    @Column(nullable = true)
    private LocalDateTime saleDate;

    // NEW: Strict Enterprise Accountability
    @Column(nullable = true)
    private String attendantName;
}