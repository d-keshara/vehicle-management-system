package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "service_booking")
public class ServiceBooking {

    // PENDING (requested) -> CONFIRMED (technician + bay assigned) -> IN_PROGRESS
    // <-> DELAYED -> COMPLETED -> PAID, or CANCELLED. See ServiceBookingService.
    public static final String PENDING = "PENDING";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String IN_PROGRESS = "IN_PROGRESS";
    public static final String DELAYED = "DELAYED";
    public static final String COMPLETED = "COMPLETED";
    public static final String PAID = "PAID";
    public static final String CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long bookingID;

    // Optimistic locking: two people acting on the same job at once (e.g. a double
    // "Complete") can't both succeed and deduct the parts twice.
    @Version
    @Column(nullable = false, columnDefinition = "BIGINT NOT NULL DEFAULT 0")
    private long version;

    private String customerUsername;

    // Who brought the car in, for walk-in jobs with no web account; the
    // invoice is made out to this name.
    private String walkInName;
    private String walkInPhone;

    @Column(nullable = false)
    private String vehicleRegNo;

    @Column(nullable = false)
    private String servicePackage;

    // Package booked (null for legacy bookings that only stored the name).
    private Long packageId;

    // Package price at the time of booking; the default labour charge.
    private Double quotedPrice;

    // Minutes the job occupies a bay (from the package at booking time).
    private Integer durationMinutes;

    @Column(nullable = false)
    private LocalDateTime preferredDate;

    @Column(nullable = false)
    private String status = PENDING;

    // Legacy numeric id (unused: the old UI always sent 999). Kept for old rows.
    private Long assignedTechnicianID;
    // Login of the technician assigned to the job.
    private String assignedTechnicianUsername;
    private String assignedServiceBay;

    // The manager who allocated the technician and bay, and when. A job can only be
    // started or completed once this is set — the allocation is the manager's decision.
    private String assignedBy;
    private LocalDateTime assignedAt;
    private String technicianName;

    @Column(columnDefinition = "TEXT")
    private String customerNotes;

    @Column(columnDefinition = "TEXT")
    private String managerNotes;

    @Column(columnDefinition = "TEXT")
    private String technicianNotes;

    @Column(length = 500)
    private String delayReason;

    @Column(length = 500)
    private String cancelReason;

    private String cancelledBy;

    private LocalDateTime startedAt;
    private LocalDateTime completedAt;

    // Vehicle released to the customer: only after the bill is fully paid.
    private LocalDateTime handedOverAt;
    private String handedOverBy;

    // --- REAL-WORLD STRICT FINANCIAL LINKAGE ---
    private Double totalPartsCost = 0.0;
    private Double laborCharge = 0.0;

    // NEW: Explicit Accounting Columns for Auditing
    private Double subTotal = 0.0;
    private Double discountAmount = 0.0;
    private Double taxAmount = 0.0;
    private Double netTotal = 0.0;

    @Column(columnDefinition = "TEXT")
    private String partsUsedSummary;

    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }

    // Bay time the job needs; legacy bookings without a duration count as an hour.
    public int getEffectiveDurationMinutes() {
        return durationMinutes == null || durationMinutes <= 0 ? 60 : durationMinutes;
    }

    public LocalDateTime getScheduledEnd() {
        return preferredDate == null ? null : preferredDate.plusMinutes(getEffectiveDurationMinutes());
    }

    // Still occupying capacity (a bay / technician) in the schedule.
    public boolean isActive() {
        return PENDING.equals(status) || CONFIRMED.equals(status) || IN_PROGRESS.equals(status) || DELAYED.equals(status);
    }
}
