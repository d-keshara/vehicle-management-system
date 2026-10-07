package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

// The money the business held (cash on hand + bank) at the start of a date.
// Available funds = the latest opening balance + money in − money out since
// that date. Each re-set is a new row, so earlier balances stay on record.
@Entity
@Data
@Table(name = "funds_opening")
public class FundsOpening {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long openingId;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal openingBalance;

    // Movements on this date and later are counted on top of the balance.
    @Column(nullable = false)
    private LocalDate asOfDate;

    @Column(length = 200)
    private String note;

    private String setBy;

    private LocalDateTime setAt;
}
