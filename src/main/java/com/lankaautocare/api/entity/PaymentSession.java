package com.lankaautocare.api.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

// One visit to the payment gateway: created when a customer chooses to pay a
// bill online, opened on the gateway page by its token, and closed when the
// payment is approved, fails too many times, is cancelled or times out.
// It holds what is being paid — never card, account or OTP details.
@Entity
@Data
@Table(name = "payment_session", indexes = @Index(columnList = "invoiceId"))
public class PaymentSession {

    public static final String PENDING = "PENDING";
    // Only while one payment attempt is being charged (see PaymentSessionRepository.claim).
    public static final String PROCESSING = "PROCESSING";
    public static final String PAID = "PAID";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";
    public static final String EXPIRED = "EXPIRED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long sessionId;

    // Unguessable id used in the gateway page address.
    @Column(nullable = false, unique = true, length = 40)
    private String token;

    @Column(nullable = false)
    private Long invoiceId;

    @Column(nullable = false, length = 20)
    private String invoiceNumber;

    @Column(nullable = false)
    private String customerUsername;

    // Money to charge through the gateway.
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    // Loyalty points to redeem when the charge succeeds (not before, so a
    // cancelled checkout doesn't spend them).
    @Column(nullable = false)
    private int pointsToRedeem;

    @Column(nullable = false, length = 20)
    private String status = PENDING;

    @Column(nullable = false)
    private int failedAttempts;

    @Column(length = 200)
    private String lastError;

    // Set on success: the gateway reference and the receipt issued for it.
    @Column(length = 60)
    private String reference;

    @Column(length = 20)
    private String receiptNumber;

    @Column(length = 80)
    private String methodLabel;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    private LocalDateTime completedAt;
}
