package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "fuel_sale")
public class FuelSale {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long saleId;

    @Column(nullable = false)
    private String fuelType;

    @Column(name = "pump_number", nullable = false)
    private Integer pumpNumber;

    @Column(nullable = false)
    private Double litersPumped;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal totalCost;

    @Column(nullable = true, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    @Column(nullable = true)
    private String paymentMethod = "CASH";

    @Column(nullable = true)
    private LocalDateTime saleDate;

    @Column(nullable = true, length = 20)
    private String vehicleRegNo;

    @Column(nullable = true)
    private Long fuelPassId;

    @Column(nullable = true, length = 30)
    private String quotaSource;

    @Column(nullable = true, length = 40)
    private String quotaReference;

    @Column(nullable = true)
    private String attendantName;

    @Column(nullable = true)
    private String recordedBy;

    @Column(nullable = true)
    private Long shiftId;

    @Column(nullable = true)
    private String status = "COMPLETED";

    @Column(nullable = true)
    private String voidReason;

    @Column(nullable = true)
    private String voidedBy;

    @Column(nullable = true)
    private LocalDateTime voidedAt;

    // Loyalty points the rewards card earned on this sale. Only set in the response
    // to the sale itself, so the pump screen can tell the driver; the ledger keeps the record.
    @Transient
    private Integer pointsEarned;

    public boolean isVoided() {
        return "VOIDED".equals(status);
    }

    public boolean isCash() {
        return paymentMethod == null || "CASH".equals(paymentMethod);
    }
}