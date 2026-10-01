package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// Stock ledger: one row for every change to a part's quantity, so current stock
// can always be explained (and shrinkage spotted).
@Entity
@Data
@Table(name = "stock_movement", indexes = {
        @Index(columnList = "partId"),
        @Index(columnList = "createdAt")
})
public class StockMovement {

    public static final String INITIAL = "INITIAL";                    // stock registered with a new part
    public static final String PURCHASE = "PURCHASE";                  // purchase order received
    public static final String JOB_USAGE = "JOB_USAGE";                // used on a workshop job
    public static final String POS_SALE = "POS_SALE";                  // sold over the counter
    public static final String WARRANTY_OUT = "WARRANTY_OUT";          // replacement handed to a customer under warranty
    public static final String RMA_OUT = "RMA_OUT";                    // defective stock returned to supplier
    public static final String RMA_REPLACEMENT = "RMA_REPLACEMENT";    // replacement received from supplier
    public static final String ADJUSTMENT = "ADJUSTMENT";              // physical count correction

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long movementId;

    @Column(nullable = false)
    private Long partId;

    @Column(nullable = false)
    private String partCode;

    @Column(nullable = false)
    private String partName;

    @Column(nullable = false, length = 20)
    private String type;

    // Positive = stock in, negative = stock out.
    @Column(nullable = false)
    private int quantityChange;

    @Column(nullable = false)
    private int stockAfter;

    // e.g. JOB-12, PO-00005, POS-33, RMA-0004
    private String reference;

    @Column(length = 300)
    private String reason;

    @Column(nullable = false)
    private String performedBy;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
