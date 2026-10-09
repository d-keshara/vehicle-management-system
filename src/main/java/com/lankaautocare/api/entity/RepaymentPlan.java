package com.lankaautocare.api.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "repayment_plan")
public class RepaymentPlan {

    public static final String WEEKLY = "WEEKLY";
    public static final String FORTNIGHTLY = "FORTNIGHTLY";
    public static final String MONTHLY = "MONTHLY";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long planId;

    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invoice_id", nullable = false, unique = true)
    private CustomerInvoice invoice;

    @Column(nullable = false)
    private int installments;

    @Column(nullable = false, length = 20)
    private String frequency;

    @Column(nullable = false)
    private LocalDate firstDueDate;

    // Balance being spread over the instalments when the plan was agreed.
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal plannedAmount;

    // What had already been paid on the invoice at that moment.
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal paidBeforePlan;

    @Column(length = 200)
    private String note;

    @Column(nullable = false)
    private String createdBy;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    public Long getInvoiceId() {
        return invoice == null ? null : invoice.getInvoiceId();
    }
}
