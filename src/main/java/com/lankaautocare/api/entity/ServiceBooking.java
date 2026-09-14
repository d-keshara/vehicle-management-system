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

    @Column(nullable = false)
    private String vehicleRegNo; // Links to CustomerProfile

    @Column(nullable = false)
    private String servicePackage; // e.g., Full Service, Oil Change

    @Column(nullable = false)
    private LocalDateTime preferredDate;

    private String status = "PENDING"; // PENDING, CONFIRMED, IN_PROGRESS, COMPLETED

    // These will be updated later by the Service Manager (PBI-06)
    private Long assignedTechnicianID;
    private String assignedServiceBay;

    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}