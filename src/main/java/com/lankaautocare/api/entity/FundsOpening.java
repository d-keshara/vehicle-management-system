package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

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
