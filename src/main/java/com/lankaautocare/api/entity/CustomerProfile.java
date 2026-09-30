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

    // Login that owns this profile (UserAccount.username). Null for walk-in
    // customers the CRO registered who have no web account yet.
    @Column(nullable = true, unique = true)
    private String username;

    // --- Loyalty / membership (nullable so existing rows migrate cleanly) ---
    @Column(nullable = true)
    private Integer loyaltyPoints;

    @Column(nullable = true)
    private Integer lifetimePoints;

    @PrePersist
    protected void onCreate() {
        registeredAt = LocalDateTime.now();
        if (loyaltyPoints == null) loyaltyPoints = 0;
        if (lifetimePoints == null) lifetimePoints = 0;
    }

    public int getLoyaltyPoints() {
        return loyaltyPoints == null ? 0 : loyaltyPoints;
    }

    public int getLifetimePoints() {
        return lifetimePoints == null ? 0 : lifetimePoints;
    }

    // Tier by lifetime points (never reduced by redemptions), using the thresholds
    // the CRO has configured — see MembershipTiers / LoyaltySettingsService.
    public String getMembershipTier() {
        return MembershipTiers.tierFor(getLifetimePoints());
    }

    // Null once the customer is PLATINUM.
    public String getNextTier() {
        int lifetime = getLifetimePoints();
        if (lifetime < MembershipTiers.silver()) return "SILVER";
        if (lifetime < MembershipTiers.gold()) return "GOLD";
        if (lifetime < MembershipTiers.platinum()) return "PLATINUM";
        return null;
    }

    // Lifetime points the next tier starts at (null once PLATINUM).
    public Integer getNextTierAt() {
        String next = getNextTier();
        if (next == null) return null;
        return switch (next) {
            case "SILVER" -> MembershipTiers.silver();
            case "GOLD" -> MembershipTiers.gold();
            default -> MembershipTiers.platinum();
        };
    }

    public Integer getPointsToNextTier() {
        Integer at = getNextTierAt();
        return at == null ? null : at - getLifetimePoints();
    }
}
