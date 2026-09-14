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
    private String vehicleRegNo;

    @Column(nullable = false)
    private String servicePackage;

    @Column(nullable = false)
    private LocalDateTime preferredDate;

    @Column(nullable = false)
    private String status = "PENDING";
}