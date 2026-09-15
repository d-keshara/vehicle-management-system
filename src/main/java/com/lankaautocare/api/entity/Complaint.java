package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "complaint_ticket")
public class Complaint {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long ticketId;

    @Column(nullable = false)
    private String customerName;

    @Column(nullable = false, length = 500)
    private String issueDescription;

    @Column(nullable = false)
    private String status; // "OPEN", "IN_PROGRESS", "RESOLVED"

    @Column(nullable = true)
    private String assignedStaff; // Can be null until a manager assigns it

    @Column(nullable = false, updatable = false)
    private LocalDateTime dateReported;

    @PrePersist
    protected void onCreate() {
        this.dateReported = LocalDateTime.now();
        if (this.status == null) {
            this.status = "OPEN"; // Default status when a customer logs an issue
        }
    }
}