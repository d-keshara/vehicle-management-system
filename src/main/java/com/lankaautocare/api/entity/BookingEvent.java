package com.lankaautocare.api.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// One step in a booking's progress timeline (shown to staff and the customer).
@Entity
@Data
@Table(name = "booking_event")
public class BookingEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long eventId;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id", nullable = false)
    private ServiceBooking booking;

    // BOOKED, CONFIRMED, RESCHEDULED, STARTED, DELAYED, RESUMED, COMPLETED, PAID, CANCELLED, REQUEUED
    @Column(nullable = false, length = 20)
    private String action;

    private String fromStatus;
    private String toStatus;

    @Column(length = 500)
    private String note;

    @Column(nullable = false)
    private String performedBy;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
