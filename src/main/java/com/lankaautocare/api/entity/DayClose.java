package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

// End-of-day reconciliation of counter takings: what the system recorded for
// the day next to what Finance counted in the drawer and confirmed with the
// bank. The "expected" figures are a snapshot taken when the day was closed,
// so a payment added afterwards shows up as a mismatch.
@Entity
@Data
@Table(name = "day_close")
public class DayClose {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long closeId;

    @Column(nullable = false, unique = true)
    private LocalDate businessDate;

    // Cash taken on invoices minus cash expenses paid from the drawer.
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal expectedCash;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal countedCash;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal expectedCard;

    // Card terminal settlement total for the day.
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal settledCard;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal expectedTransfer;

    // Transfers actually seen on the bank statement.
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal confirmedTransfer;

    @Column(length = 300)
    private String note;

    @Column(nullable = false)
    private String closedBy;

    @Column(nullable = false)
    private LocalDateTime closedAt;

    public BigDecimal getCashVariance() {
        return countedCash.subtract(expectedCash);
    }

    public BigDecimal getCardVariance() {
        return settledCard.subtract(expectedCard);
    }

    public BigDecimal getTransferVariance() {
        return confirmedTransfer.subtract(expectedTransfer);
    }
}
