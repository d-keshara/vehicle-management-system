package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "service_booking")
public class ServiceBooking {

    // Booking status flow
    // PENDING -> CONFIRMED -> IN_PROGRESS -> DELAYED -> COMPLETED -> PAID
    // A booking can also be CANCELLED.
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

    // Optimistic locking
    @Version
    @Column(nullable = false, columnDefinition = "BIGINT NOT NULL DEFAULT 0")
    private long version;

    private String customerUsername;

    // Details for walk-in customers
    private String walkInName;
    private String walkInPhone;

    @Column(nullable = false)
    private String vehicleRegNo;

    @Column(nullable = false)
    private String servicePackage;

    // Selected service package ID
    private Long packageId;

    // Package price when the booking was made
    private Double quotedPrice;

    // Time needed for the service
    private Integer durationMinutes;

    @Column(nullable = false)
    private LocalDateTime preferredDate;

    @Column(nullable = false)
    private String status = PENDING;

    // Old technician ID kept for existing bookings
    private Long assignedTechnicianID;
    // Assigned technician username
    private String assignedTechnicianUsername;
    // Assigned service bay
    private String assignedServiceBay;

    // Manager who assigned the technician and bay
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

    // Vehicle handover details
    private LocalDateTime handedOverAt;
    private String handedOverBy;

    // Cost details
    private Double totalPartsCost = 0.0;
    private Double laborCharge = 0.0;

    // Invoice amounts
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

    // Returns the service duration
    public int getEffectiveDurationMinutes() {
        return durationMinutes == null || durationMinutes <= 0 ? 60 : durationMinutes;
    }

    // Returns the expected end time
    public LocalDateTime getScheduledEnd() {
        return preferredDate == null ? null : preferredDate.plusMinutes(getEffectiveDurationMinutes());
    }

    // Checks if the booking is still active
    public boolean isActive() {
        return PENDING.equals(status) || CONFIRMED.equals(status) || IN_PROGRESS.equals(status) || DELAYED.equals(status);
    }
}
