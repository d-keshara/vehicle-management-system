package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

@Entity
@Data
@Table(name = "pricing_rule")
public class PricingRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String ruleName; // e.g., "VAT", "Holiday Discount"

    @Column(nullable = false)
    private String ruleType; // "TAX" or "DISCOUNT"

    @Column(nullable = false)
    private Double percentage; // e.g., 18.0 for 18%

    @Column(nullable = false)
    private Boolean isActive = false;
}