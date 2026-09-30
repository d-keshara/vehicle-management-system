package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

// A single-use "forgot password" code (6 digits, emailed). Only a BCrypt
// hash of the code is stored (column kept as tokenHash for existing
// databases), and wrong guesses are counted so the code can't be brute-forced.
@Entity
@Data
@Table(name = "password_reset_token", indexes = @Index(columnList = "tokenHash", unique = true))
public class PasswordResetToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false, length = 64)
    private String tokenHash;

    // Wrong codes entered against this reset. Null on rows from before this column.
    @Column(nullable = true)
    private Integer attempts = 0;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    // Set when used — or when superseded by a newer link or a completed reset.
    @Column(nullable = true)
    private LocalDateTime usedAt;

    public boolean isUsable() {
        return usedAt == null && expiresAt.isAfter(LocalDateTime.now());
    }
}
