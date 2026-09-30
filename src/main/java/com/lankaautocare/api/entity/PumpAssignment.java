package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "pump_assignment")
public class PumpAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Integer pumpNumber;

    @Column(nullable = false)
    private String attendantUsername;

    @Column(nullable = false)
    private String status = "ACTIVE"; // "ACTIVE" or "ENDED"

    @Column(nullable = false)
    private LocalDateTime shiftStartedAt;

    @Column(nullable = true)
    private LocalDateTime shiftEndedAt;

    // Pump totalizer (cumulative liters) readings. The meter never goes
    // backwards, so closing - opening is the fuel that physically left the
    // pump during the shift, independent of what was typed into the POS.
    // Nullable for shifts opened before meter readings were recorded.
    @Column(nullable = true)
    private Double openingMeterReading;

    @Column(nullable = true)
    private Double closingMeterReading;

    @PrePersist
    protected void onCreate() {
        shiftStartedAt = LocalDateTime.now();
    }
}