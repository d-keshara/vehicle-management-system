package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;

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
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal pricePerLiter = BigDecimal.ZERO;

    // Stock level (liters) at or below which the tank needs reordering.
    // Nullable: tanks without one fall back to a 20%-of-capacity warning.
    @Column(nullable = true)
    private Double reorderLevel;
}