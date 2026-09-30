package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

// Every change to a tank's pump price. Without this there was no way to
// answer "what was diesel selling for last Tuesday?" or who changed it.
@Entity
@Data
@Table(name = "fuel_price_history")
public class FuelPriceHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long tankId;

    @Column(nullable = false)
    private String fuelType;

    @Column(nullable = true, precision = 12, scale = 2)
    private BigDecimal oldPrice;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal newPrice;

    // MANUAL (dashboard) or DELIVERY (set while receiving a bowser)
    @Column(nullable = false)
    private String source;

    // e.g. "FD-00012" when the change came with a delivery
    @Column(nullable = true)
    private String reference;

    @Column(nullable = false)
    private String changedBy;

    @Column(nullable = false)
    private LocalDateTime changedAt;
}
