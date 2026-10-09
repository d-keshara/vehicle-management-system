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

    @Column(nullable = true)
    private Long supplierId;

    @Column(nullable = true)
    private Boolean active = true;

    @Column(nullable = true)
    private Boolean mustChangePassword = false;

    @Column(nullable = true)
    private java.time.LocalDateTime lastLoginAt;

    @Column(nullable = true)
    private java.time.LocalDateTime passwordChangedAt;

    // Contact details shown on the profile page; the user maintains them.
    @Column(nullable = true, length = 20)
    private String phone;

    @Column(nullable = true, length = 200)
    private String addressLine;

    @Column(nullable = true, length = 80)
    private String city;

    // When the account was created (null for accounts older than this column).
    @Column(nullable = true, updatable = false)
    private java.time.LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) createdAt = java.time.LocalDateTime.now();
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isAccountEnabled() {
        return active == null || active;
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isPasswordChangeRequired() {
        return Boolean.TRUE.equals(mustChangePassword);
    }
}

