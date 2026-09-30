package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

// A staff member's request for time off. Approved leave blocks rostering on
// those days and cancels any shifts already scheduled.
@Entity
@Data
@Table(name = "staff_leave", indexes = @Index(columnList = "staffUsername"))
public class StaffLeave {

    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long leaveId;

    @Column(nullable = false)
    private String staffUsername;

    @Column(nullable = false)
    private String staffName;

    @Column(nullable = false)
    private String role;

    @Column(nullable = false)
    private LocalDate fromDate;

    @Column(nullable = false)
    private LocalDate toDate;

    @Column(nullable = false, length = 300)
    private String reason;

    @Column(nullable = false)
    private String status = PENDING;

    private String reviewedBy;
    private LocalDateTime reviewedAt;

    @Column(length = 300)
    private String reviewNote;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public long getDays() {
        return java.time.temporal.ChronoUnit.DAYS.between(fromDate, toDate) + 1;
    }
}
