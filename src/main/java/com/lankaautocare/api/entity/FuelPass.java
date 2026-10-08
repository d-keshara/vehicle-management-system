package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// A vehicle's fuel rewards card: the QR code a driver shows at the pump to earn
// loyalty points on the litres bought. It carries no fuel quota — the government's
// National Fuel Pass is the only quota, and it is deducted in the official app.
@Entity
@Data
@Table(name = "fuel_pass")
public class FuelPass {

    public static final String ACTIVE = "ACTIVE";
    public static final String SUSPENDED = "SUSPENDED";

    // What the QR code contains: this prefix followed by the pass code.
    public static final String QR_PREFIX = "LAC-FUELPASS:";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long passId;

    // Random and unguessable, so a pass can't be forged from a number plate.
    @Column(nullable = false, unique = true, length = 20)
    private String code;

    // One pass per vehicle.
    @Column(nullable = false, unique = true, length = 20)
    private String vehicleRegNo;

    private String ownerName;

    // The customer's web account, when the pass was issued to one.
    private String customerUsername;

    @Column(nullable = false, length = 20)
    private String status = ACTIVE;

    @Column(nullable = false)
    private String issuedBy;

    @Column(nullable = false, updatable = false)
    private LocalDateTime issuedAt;

    @PrePersist
    protected void onCreate() {
        issuedAt = LocalDateTime.now();
    }

    public String getQrText() {
        return QR_PREFIX + code;
    }
}
