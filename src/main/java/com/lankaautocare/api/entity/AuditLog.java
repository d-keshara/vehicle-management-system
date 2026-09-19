package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Table(name = "audit_logs")
@Data
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String action; // e.g., "CREATE_POS_TRANSACTION", "DELETE_USER"

    @Column(nullable = false, length = 500)
    private String description; // e.g., "Processed checkout for customer: John Doe"

    @Column(nullable = false)
    private String performedBy; // Captures the exact username from the JWT token

    @Column(nullable = false)
    private LocalDateTime timestamp;
}