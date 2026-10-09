package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Data
@Table(name = "fuel_delivery")
public class FuelDelivery {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String supplierName;

    @Column(nullable = true)
    private Long supplierId;

    @Column(nullable = false)
    private String fuelType;

    @Column(nullable = false)
    private Double litersOrdered;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal agreedPricePerLiter;

    @Column(nullable = true, precision = 12, scale = 2)
    private BigDecimal orderedPricePerLiter;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal totalExpectedValue;

    @Column(nullable = true)
    private Double litersReceived;

    @Column(nullable = false)
    private String status = "ORDERED"; // ORDERED -> DISPATCHED -> RECEIVED, or ORDERED -> CANCELLED

    @Column(nullable = true)
    private LocalDate receivedDate;

    @Column(nullable = true)
    private String deliveryNoteNumber;

    @Column(nullable = true)
    private String vehicleNumber;

    @Column(nullable = true)
    private Long payableId;

    @Column(nullable = true, length = 500)
    private String cancelReason;

    @Column(nullable = true)
    private String cancelledBy;
}
