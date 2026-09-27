package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

@Entity
@Data
@Table(name = "fuel_tank")
public class FuelTank {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long tankId;

    @Column(nullable = false, unique = true)
    private String fuelType; // e.g., "Petrol 92", "Diesel"

    @Column(nullable = false)
    private Double capacity;

    @Column(nullable = false)
    private Double currentStock;

    // NEW: Enterprise Pricing Truth
    @Column(nullable = false)
    private Double pricePerLiter = 0.0;
}