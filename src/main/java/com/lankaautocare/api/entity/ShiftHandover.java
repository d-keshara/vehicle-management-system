package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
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

    // Sum of non-voided CASH sales in the shift
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal expectedCash;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal declaredCash;

    // declaredCash - expectedCash
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal variance;

    // Card / QR takings in the same shift. Not in the drawer, so not part of
    // the cash variance, but shown so the shift's full revenue is visible.
    @Column(nullable = true, precision = 12, scale = 2)
    private BigDecimal nonCashSales;

    // NEEDS_COUNT   -> shift was auto-closed; supervisor must enter cash + meter
    // PENDING_AUDIT -> counted, waiting for Finance
    // APPROVED / REJECTED -> Finance decision (a rejected one can be recounted)
    // SYSTEM_FORCE_CLOSED is a legacy value treated the same as NEEDS_COUNT.
    @Column(nullable = false)
    private String status = "PENDING_AUDIT";

    // The PumpAssignment this handover closes.
    @Column(nullable = true)
    private Long assignmentId;

    // --- Meter reconciliation (all nullable for legacy rows) ---
    @Column(nullable = true)
    private Double openingMeterReading;

    @Column(nullable = true)
    private Double closingMeterReading;

    // closing - opening: liters that physically left the pump
    @Column(nullable = true)
    private Double meterLiters;

    // Sum of non-voided POS sales in the shift
    @Column(nullable = true)
    private Double recordedLiters;

    // meterLiters - recordedLiters. Positive = fuel dispensed but never rung
    // up (the classic pump-side leak); negative = sales keyed with no fuel.
    @Column(nullable = true)
    private Double literVariance;

    // --- Finance review ---
    @Column(nullable = true)
    private String reviewedBy;

    @Column(nullable = true)
    private LocalDateTime reviewedAt;

    @Column(nullable = true, length = 500)
    private String reviewNote;
}