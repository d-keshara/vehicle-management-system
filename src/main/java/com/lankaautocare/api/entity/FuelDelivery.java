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

    // The supplier company (Supplier.id). supplierName is kept as the
    // display label / historical snapshot; ownership and financial
    // reporting use this id. Null only for rows not yet backfilled
    // (see SupplierBackfill) or bills from non-registered payees.
    @Column(nullable = true)
    private Long supplierId;

    @Column(nullable = false)
    private String fuelType;

    @Column(nullable = false)
    private Double litersOrdered;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal agreedPricePerLiter;

    // The supervisor's price at order time. agreedPricePerLiter is overwritten
    // by the supplier's confirmed price at dispatch; keeping the original
    // lets the supervisor see any change before accepting the delivery.
    @Column(nullable = true, precision = 12, scale = 2)
    private BigDecimal orderedPricePerLiter;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal totalExpectedValue;

    // Filled in at receiving time — the actual dip-measured amount, which can
    // legitimately differ from litersOrdered (temperature expansion, bowser
    // measurement tolerance). Billing is based on this figure, not the
    // original order, so the invoice always reflects what genuinely arrived.
    @Column(nullable = true)
    private Double litersReceived;

    @Column(nullable = false)
    private String status = "ORDERED"; // ORDERED -> DISPATCHED -> RECEIVED, or ORDERED -> CANCELLED

    @Column(nullable = true)
    private LocalDate receivedDate;

    // Paper trail captured at receiving: the supplier's delivery note and
    // the bowser that brought it.
    @Column(nullable = true)
    private String deliveryNoteNumber;

    @Column(nullable = true)
    private String vehicleNumber;

    // The Accounts Payable invoice raised for this delivery, so a bill can
    // be traced back to the fuel it paid for (and vice versa).
    @Column(nullable = true)
    private Long payableId;

    @Column(nullable = true, length = 500)
    private String cancelReason;

    @Column(nullable = true)
    private String cancelledBy;
}
