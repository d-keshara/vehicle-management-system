package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "customer_profile")
public class CustomerProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long customerID;

    @Column(nullable = false)
    private String name;


    // NEW: Unique email for the customer
    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false, unique = true)
    private String vehicleRegNo;

    @Column(nullable = false)
    private String contactNumber;

    private LocalDateTime registeredAt;

    @PrePersist
    protected void onCreate() {
        registeredAt = LocalDateTime.now();
    }
}