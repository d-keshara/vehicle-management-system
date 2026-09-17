package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Data
@Table(name = "rma_request")
public class RmaRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String partName;

    @Column(nullable = false)
    private String partCode;

    @Column(nullable = false)
    private Integer quantity;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(nullable = false)
    private String status; // "PENDING", "APPROVED_REPLACEMENT", "REJECTED"

    @Column(nullable = false)
    private LocalDateTime dateLogged;

    // Automatically set default values before saving to the database
    @PrePersist
    protected void onCreate() {
        this.dateLogged = LocalDateTime.now();
        if (this.status == null) {
            this.status = "PENDING";
        }
    }
}