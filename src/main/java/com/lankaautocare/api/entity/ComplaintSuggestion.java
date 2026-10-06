package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// The AI's suggestion for sorting one ticket: which department, how urgent, a
// one-line summary and a first step for staff. Only ever shown to staff, and only
// a suggestion: changing the ticket still takes a person using the normal controls.
@Entity
@Data
@Table(name = "complaint_suggestion")
public class ComplaintSuggestion {

    public static final String PENDING = "PENDING";         // queued for the model
    public static final String READY = "READY";
    public static final String UNAVAILABLE = "UNAVAILABLE"; // AI off, busy or gave an unusable answer

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private Long ticketId;

    @Column(nullable = false, length = 20)
    private String status;

    // FUEL / FINANCE / SERVICE / WEB / GENERAL, and the desk that category routes to.
    @Column(length = 20)
    private String category;

    private String desk;

    // LOW / MEDIUM / HIGH / URGENT
    @Column(length = 10)
    private String priority;

    @Column(length = 300)
    private String summary;

    @Column(length = 400)
    private String nextStep;

    private String model;

    private Long millis;

    @Column(nullable = false)
    private LocalDateTime requestedAt;

    private LocalDateTime completedAt;
}
