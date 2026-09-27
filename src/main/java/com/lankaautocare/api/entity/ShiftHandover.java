package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "shift_handover")
public class ShiftHandover {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Integer pumpNumber;

    @Column(nullable = false)
    private String attendantUsername;

    @Column(nullable = false)
    private String supervisorUsername;

    @Column(nullable = false)
    private LocalDateTime shiftStartedAt;

    @Column(nullable = false)
    private LocalDateTime shiftEndedAt;

    @Column(nullable = false)
    private Double expectedCash;

    @Column(nullable = false)
    private Double declaredCash;

    @Column(nullable = false)
    private Double variance;

    // e.g., "PENDING_AUDIT", "APPROVED"
    @Column(nullable = false)
    private String status = "PENDING_AUDIT";
}