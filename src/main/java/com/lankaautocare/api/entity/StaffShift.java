package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "staff_shift", indexes = {
        @Index(columnList = "shiftDate"),
        @Index(columnList = "staffUsername")
})
public class StaffShift {


    public static final String SCHEDULED = "SCHEDULED";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String CHECKED_IN = "CHECKED_IN";
    public static final String COMPLETED = "COMPLETED";
    public static final String ABSENT = "ABSENT";
    public static final String CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long shiftId;

    // Display name (full name at the time of scheduling).
    @Column(nullable = false)
    private String staffName;

    // Login of the staff member; the reliable link to UserAccount. Nullable only
    // for shifts created before this column existed (backfilled at startup).
    @Column(nullable = true)
    private String staffUsername;

    @Column(nullable = false)
    private String role; // e.g., "TECHNICIAN", "FUEL_ATTENDANT"

    @Column(nullable = false)
    private LocalDate shiftDate;

    @Column(nullable = false)
    private String shiftType; // "MORNING", "AFTERNOON", "NIGHT" — see ShiftBlock

    @Column(nullable = false)
    private String status = SCHEDULED;

    // Where the person works this shift: a service bay for technicians
    // ("Bay 2 - Alignment & Suspension") or a pump for attendants ("Pump 3").
    @Column(nullable = true)
    private String assignment;

    // --- Attendance ---
    @Column(nullable = true)
    private LocalDateTime clockInAt;

    @Column(nullable = true)
    private LocalDateTime clockOutAt;

    // Minutes after the grace period that the person clocked in (0 = on time).
    @Column(nullable = true)
    private Integer lateMinutes;

    // True when the system clocked the person out because they forgot.
    @Column(nullable = true)
    private Boolean autoClosed;

    // Manager notes: corrections, absence reasons, cancellations.
    @Column(nullable = true, length = 500)
    private String notes;

    @Column(nullable = true)
    private String createdBy;

    // When this person was put on this shift. A shift added after its block has
    // started (someone called in to cover) counts lateness and no-shows from here.
    @Column(nullable = true)
    private LocalDateTime rosteredAt;

    // Null (rather than an exception) for a legacy row with an unknown block, so
    // one bad record can't break serialising the whole roster.
    @com.fasterxml.jackson.annotation.JsonIgnore
    public ShiftBlock getBlock() {
        try {
            return ShiftBlock.parse(shiftType);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public LocalDateTime getScheduledStart() {
        ShiftBlock block = getBlock();
        return block == null || shiftDate == null ? null : block.startOn(shiftDate);
    }

    // The time the person was actually expected: the block start, or the moment
    // they were rostered if that was later.
    public LocalDateTime getExpectedStart() {
        LocalDateTime start = getScheduledStart();
        return start != null && rosteredAt != null && rosteredAt.isAfter(start) ? rosteredAt : start;
    }

    public LocalDateTime getScheduledEnd() {
        ShiftBlock block = getBlock();
        return block == null || shiftDate == null ? null : block.endOn(shiftDate);
    }

    // Hours actually worked, from the clock-in/out times (null until clocked out).
    public Double getWorkedHours() {
        if (clockInAt == null || clockOutAt == null || clockOutAt.isBefore(clockInAt)) return null;
        return Math.round(Duration.between(clockInAt, clockOutAt).toMinutes() / 6.0) / 10.0;
    }

    public boolean isLate() {
        return lateMinutes != null && lateMinutes > 0;
    }
}
