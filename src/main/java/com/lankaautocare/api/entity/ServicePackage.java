package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// Service package with price and service duration
@Entity
@Data
@Table(name = "service_package")
public class ServicePackage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long packageId;

    @Column(nullable = false, unique = true, length = 100)
    private String name;

    @Column(length = 500)
    private String description;

    // Service price
    @Column(nullable = false)
    private Double price;

    // Service duration in minutes
    @Column(nullable = false)
    private Integer durationMinutes;

    // Package status
    @Column(nullable = false)
    private boolean active = true;

    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    protected void touch() {
        updatedAt = LocalDateTime.now();
    }
}
