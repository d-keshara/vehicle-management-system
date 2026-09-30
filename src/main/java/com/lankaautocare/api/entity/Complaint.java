package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "complaint_ticket")
public class Complaint {

    public static final String OPEN = "OPEN";
    public static final String IN_PROGRESS = "IN_PROGRESS";
    public static final String RESOLVED = "RESOLVED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long ticketId;

    @ManyToOne
    @JoinColumn(name = "customer_id", nullable = false)
    private CustomerProfile customer;

    // SMART ROUTING: Identifies the department (FUEL, FINANCE, SERVICE, WEB, GENERAL)
    @Column(nullable = false)
    private String category = "GENERAL";

    @Column(nullable = false, length = 500)
    private String issueDescription;

    @Column(nullable = false)
    private String status;

    @Column(nullable = true)
    private String assignedStaff;

    @Column(nullable = false, updatable = false)
    private LocalDateTime dateReported;

    // --- CRM lifecycle (all nullable so existing tickets migrate cleanly) ---

    // LOW / MEDIUM / HIGH / URGENT. Drives the SLA deadline below.
    @Column(nullable = true, length = 10)
    private String priority;

    // When the ticket must be resolved by before it is auto-escalated.
    @Column(nullable = true)
    private LocalDateTime slaDueAt;

    // How many times the SLA has been breached; 0 = never escalated.
    @Column(nullable = true)
    private Integer escalationLevel;

    @Column(nullable = true)
    private LocalDateTime escalatedAt;

    @Column(nullable = true)
    private LocalDateTime resolvedAt;

    @Column(nullable = true, length = 1000)
    private String resolutionNote;

    @Column(nullable = true)
    private LocalDateTime lastUpdatedAt;

    @PrePersist
    protected void onCreate() {
        this.dateReported = LocalDateTime.now();
        this.lastUpdatedAt = this.dateReported;
        if (this.status == null) {
            this.status = OPEN;
        }
        if (this.priority == null) {
            this.priority = "MEDIUM";
        }
        if (this.escalationLevel == null) {
            this.escalationLevel = 0;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.lastUpdatedAt = LocalDateTime.now();
    }

    // Tickets created before priorities existed have no value stored.
    public String getPriority() {
        return priority == null ? "MEDIUM" : priority;
    }

    public int getEscalationLevel() {
        return escalationLevel == null ? 0 : escalationLevel;
    }

    public boolean isEscalated() {
        return getEscalationLevel() > 0;
    }

    public boolean isSlaBreached() {
        return !RESOLVED.equals(status) && slaDueAt != null && slaDueAt.isBefore(LocalDateTime.now());
    }
}
