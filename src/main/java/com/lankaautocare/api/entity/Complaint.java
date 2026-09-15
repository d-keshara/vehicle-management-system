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

    // NEW: Relational link to the CustomerProfile table
    @ManyToOne
    @JoinColumn(name = "customer_id", nullable = false)
    private CustomerProfile customer;

    @Column(nullable = false, length = 500)
    private String issueDescription;

    @Column(nullable = false)
    private String status;

    @Column(nullable = true)
    private String assignedStaff;

    @Column(nullable = false, updatable = false)
    private LocalDateTime dateReported;

    @PrePersist
    protected void onCreate() {
        this.dateReported = LocalDateTime.now();
        if (this.status == null) {
            this.status = "OPEN";
        }
    }
}