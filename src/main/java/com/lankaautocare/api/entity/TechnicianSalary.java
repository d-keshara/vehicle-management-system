package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDate;

@Entity
@Data
@Table(name = "technician_salary")
public class TechnicianSalary {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long salaryId;

    @Column(nullable = false)
    private String technicianName;

    // NEW FIELD: Store the technician's email for automated dispatch
    @Column(nullable = false)
    private String technicianEmail;

    @Column(nullable = false)
    private Double hoursWorked;

    @Column(nullable = false)
    private Double hourlyRate;

    @Column(nullable = false)
    private Double totalSalary;

    @Column(nullable = false)
    private String month; // e.g., "September 2026"

    @Column(nullable = false)
    private LocalDate paymentDate;

    // Automatically calculate the total and stamp the date before saving
    @PrePersist
    protected void calculateTotal() {
        this.totalSalary = this.hoursWorked * this.hourlyRate;
        this.paymentDate = LocalDate.now();
    }
}