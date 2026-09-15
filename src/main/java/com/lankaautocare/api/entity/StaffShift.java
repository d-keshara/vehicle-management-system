package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDate;

@Entity
@Data
@Table(name = "staff_shift")
public class StaffShift {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long shiftId;

    @Column(nullable = false)
    private String staffName;

    @Column(nullable = false)
    private String role; // e.g., "TECHNICIAN", "CASHIER"

    @Column(nullable = false)
    private LocalDate shiftDate;

    @Column(nullable = false)
    private String shiftType; // e.g., "MORNING", "EVENING", "FULL_DAY"
}