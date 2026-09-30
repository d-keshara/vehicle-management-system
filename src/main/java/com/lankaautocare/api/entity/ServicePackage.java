package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// A bookable workshop service with its price and how long it occupies a bay.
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

    // Base labour/service price quoted to the customer (parts are added at completion).
    @Column(nullable = false)
    private Double price;

    // Minutes the job occupies a bay; drives slot capacity.
    @Column(nullable = false)
    private Integer durationMinutes;

    // Retired packages stay for history but can't be booked.
    @Column(nullable = false)
    private boolean active = true;

    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    protected void touch() {
        updatedAt = LocalDateTime.now();
    }
}
