package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "service_booking")
public class ServiceBooking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long bookingID;

    private String customerUsername;

    @Column(nullable = false)
    private String vehicleRegNo;

    @Column(nullable = false)
    private String servicePackage;

    @Column(nullable = false)
    private LocalDateTime preferredDate;

    @Column(nullable = false)
    private String status = "PENDING";

    private Long assignedTechnicianID;
    private String assignedServiceBay;
    private String technicianName;

    @Column(columnDefinition = "TEXT")
    private String managerNotes;

    @Column(columnDefinition = "TEXT")
    private String technicianNotes;

    // --- REAL-WORLD STRICT FINANCIAL LINKAGE ---
    private Double totalPartsCost = 0.0;
    private Double laborCharge = 0.0;

    // NEW: Explicit Accounting Columns for Auditing
    private Double subTotal = 0.0;
    private Double discountAmount = 0.0;
    private Double taxAmount = 0.0;
    private Double netTotal = 0.0;

    @Column(columnDefinition = "TEXT")
    private String partsUsedSummary;

    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}