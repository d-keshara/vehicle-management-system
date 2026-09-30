package com.lankaautocare.api.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// One entry in a ticket's lifecycle timeline: created, assigned, priority
// changed, escalated, resolved, reopened. Shown to staff (and, minus internal
// entries, to the customer) so every complaint has a full audit trail.
@Entity
@Data
@Table(name = "complaint_event")
public class ComplaintEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long eventId;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ticket_id", nullable = false)
    private Complaint complaint;

    // SUBMITTED, ASSIGNED, PRIORITY_CHANGED, ESCALATED, RESOLVED, REOPENED
    @Column(nullable = false, length = 30)
    private String action;

    private String fromValue;
    private String toValue;

    @Column(length = 1000)
    private String note;

    @Column(nullable = false)
    private String performedBy;

    // Internal events (escalations, priority changes) are hidden from the customer.
    @Column(nullable = false)
    private boolean internalOnly;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
