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

    // Pump price at the moment of sale. The tank's price changes over time,
    // so without this a past sale's total can't be explained or audited.
    // Null only on sales recorded before this column existed.
    @Column(nullable = true, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    // CASH, CARD or QR. Only CASH belongs in the attendant's drawer, so only
    // CASH counts toward a shift's expected cash. Null (legacy) = CASH.
    @Column(nullable = true)
    private String paymentMethod = "CASH";

    @Column(nullable = true)
    private LocalDateTime saleDate;

    // Optional: the vehicle that was filled. Links the sale to a registered
    // customer so they can see it and download the receipt from their portal.
    @Column(nullable = true, length = 20)
    private String vehicleRegNo;

    // The fuel rewards card scanned for this sale; its owner earns points on the litres.
    @Column(nullable = true)
    private Long fuelPassId;

    // Which quota authority cleared this sale: NATIONAL_FUEL_PASS (deducted by the attendant
    // in the official app — attested, not checked). LOCAL_PASS only on sales from before the
    // station dropped its own quota.
    @Column(nullable = true, length = 30)
    private String quotaSource;

    // The official app's reference for the deduction, when the attendant noted one.
    @Column(nullable = true, length = 40)
    private String quotaReference;

    // NEW: Strict Enterprise Accountability
    // The attendant whose shift (and cash drawer) this sale belongs to.
    @Column(nullable = true)
    private String attendantName;

    // Who actually keyed the sale in — the attendant themselves, or a
    // supervisor covering for them. Differs from attendantName only in the
    // second case.
    @Column(nullable = true)
    private String recordedBy;

    // The PumpAssignment (shift) this sale was taken under. Reconciliation
    // sums sales by this id rather than guessing from attendant + time.
    // Null only on sales recorded before this column existed.
    @Column(nullable = true)
    private Long shiftId;

    // COMPLETED or VOIDED. Voids are never deleted — the row stays for the
    // audit trail and simply stops counting toward stock, cash and revenue.
    // Nullable so existing rows survive ddl-auto=update; null means COMPLETED.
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