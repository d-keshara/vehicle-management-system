package com.lankaautocare.api.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;
import lombok.Data;

@Entity
@Data
@Table(name = "user_account")
public class UserAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String username;

    // SECURITY FIX: Prevents the password hash from ever being sent to the browser
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Column(nullable = false)
    private String password;

    @Column(nullable = false)
    private String role;

    @Column(nullable = false)
    private String fullName;

    @Column(nullable = false, unique = true)
    private String email;
}

// Strict Architecture Roles:
// SUPER_ADMIN, EXECUTIVE_OWNER, SYSTEM_ADMIN, CUSTOMER_RELATIONS_OFFICER,
// INVENTORY_MANAGER, SERVICE_CENTER_MANAGER, FUEL_STATION_SUPERVISOR,
// ACCOUNTS_FINANCE_OFFICER, TECHNICIAN, SUPPLIER, CUSTOMER