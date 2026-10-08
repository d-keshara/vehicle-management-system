package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// Loyalty programme rules, editable by the CRO at runtime. Single row (id = 1);
// application.properties only provides the values used to create it.
@Entity
@Data
@Table(name = "loyalty_settings")
public class LoyaltySettings {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id = SINGLETON_ID;

    // Earn rate: 1 point per this many rupees of a paid service bill.
    @Column(nullable = false)
    private int rupeesPerPoint;

    // Lifetime points at which each tier starts (Bronze starts at 0).
    @Column(nullable = false)
    private int silverPoints;

    @Column(nullable = false)
    private int goldPoints;

    @Column(nullable = false)
    private int platinumPoints;

    // Rupees one point is worth when redeemed at payment. Nullable so the
    // existing settings row migrates; treated as Rs. 1.00 until set.
    @Column(nullable = true)
    private Double pointValue;

    public double getPointValue() {
        return pointValue == null || pointValue <= 0 ? 1.0 : pointValue;
    }

    // Points per litre of fuel bought with the rewards card. Nullable so the
    // existing settings row migrates; treated as 1 until set.
    @Column(nullable = true)
    private Integer fuelPointsPerLitre;

    public int getFuelPointsPerLitre() {
        return fuelPointsPerLitre == null || fuelPointsPerLitre < 0 ? 1 : fuelPointsPerLitre;
    }

    // The value as sent, so an update that leaves it out can keep the current rate.
    public Integer fuelPointsPerLitreOrNull() {
        return fuelPointsPerLitre;
    }

    private String updatedBy;

    private LocalDateTime updatedAt;
}
