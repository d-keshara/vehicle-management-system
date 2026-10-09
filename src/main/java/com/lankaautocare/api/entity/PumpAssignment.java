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

    @Column(nullable = true)
    private Double openingMeterReading;

    @Column(nullable = true)
    private Double closingMeterReading;

    @PrePersist
    protected void onCreate() {
        shiftStartedAt = LocalDateTime.now();
    }
}