package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "tank_dip_reading")
public class TankDipReading {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long tankId;

    @Column(nullable = false)
    private String fuelType;

    // What the dip stick / gauge measured
    @Column(nullable = false)
    private Double measuredStock;

    // What the system believed was in the tank at the time
    @Column(nullable = false)
    private Double bookStock;

    // measured - book. Negative = fuel missing (loss); positive = gain.
    @Column(nullable = false)
    private Double variance;

    // Liters sold (non-voided) since the previous dip of this tank — the
    // throughput the variance is judged against.
    @Column(nullable = false)
    private Double salesSinceLastDip;

    // Allowed |variance| for this reading.
    @Column(nullable = false)
    private Double tolerance;

    @Column(nullable = false)
    private Boolean withinTolerance;

    // True if book stock was corrected to the measured figure.
    @Column(nullable = false)
    private Boolean adjusted = false;

    @Column(nullable = true, length = 500)
    private String note;

    @Column(nullable = false)
    private String recordedBy;

    @Column(nullable = false)
    private LocalDateTime recordedAt;
}
