package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.PasswordResetToken;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.PasswordResetTokenRepository;
import com.lankaautocare.api.repository.UserAccountRepository;
import com.lankaautocare.api.security.PasswordPolicy;
import com.lankaautocare.api.util.EmailTemplates;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

// "Forgot password" with a 6-digit code sent by email.
//
// Why a code rather than only a link: a link must open a page on a server
// the user can reach, so while the app runs on localhost a link clicked on
// another device leads nowhere. A code is typed into the reset page on
// whatever machine is running the app, so it works before hosting. Once
// autocare.frontend-url is a real (non-localhost) address, the email also
// carries a one-click link that fills the code in.
//
// Protections:
//  - the code is stored only as a BCrypt hash, expires after 10 minutes
//    and is invalidated after 5 wrong attempts (1-in-200,000 chance of a
//    lucky guess per code);
//  - one code per account per minute, and requests are rate-limited per
//    client IP in the controller;
//  - requesting a new code cancels the old one; a completed reset cancels all.
@Service
public class PasswordResetService {

    public enum Status { SENT, NOT_FOUND, DEACTIVATED, TOO_SOON, EMAIL_FAILED }

    public record RequestResult(Status status, String maskedEmail, long retryAfterSeconds) {}

    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private PasswordResetTokenRepository tokenRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EmailService emailService;
    @Autowired private AuditLogService auditLogService;

    @Value("${autocare.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    @Value("${autocare.password-reset.expiry-minutes:10}")
    private int expiryMinutes;

    @Value("${autocare.password-reset.cooldown-seconds:60}")
    private int cooldownSeconds;

    @Value("${autocare.password-reset.max-attempts:5}")
    private int maxAttempts;

    // Accepts a username or an email address.
    @Transactional
    public RequestResult requestReset(String identifier) {
        Optional<UserAccount> found = findAccount(identifier);
        if (found.isEmpty()) {
            auditLogService.logAction("PASSWORD_RESET_NOT_FOUND", "Reset requested for unknown account: " + safe(identifier));
            return new RequestResult(Status.NOT_FOUND, null, 0);
        }
        UserAccount user = found.get();
        String masked = maskEmail(user.getEmail());
        if (!user.isAccountEnabled()) {
            auditLogService.logAction("PASSWORD_RESET_BLOCKED", "Reset requested for deactivated account: " + user.getUsername());
            return new RequestResult(Status.DEACTIVATED, null, 0);
        }

        // One code per minute per account, so the form can't flood an inbox.
        Optional<PasswordResetToken> last = tokenRepository.findFirstByUserIdOrderByCreatedAtDesc(user.getId());
        if (last.isPresent()) {
            long elapsed = Duration.between(last.get().getCreatedAt(), LocalDateTime.now()).getSeconds();
            if (elapsed < cooldownSeconds) return new RequestResult(Status.TOO_SOON, masked, cooldownSeconds - elapsed);
        }

        invalidateOpenCodes(user.getId());

        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        PasswordResetToken t = new PasswordResetToken();
        t.setUserId(user.getId());
        t.setTokenHash(passwordEncoder.encode(code));
        t.setAttempts(0);
        t.setCreatedAt(LocalDateTime.now());
        t.setExpiresAt(LocalDateTime.now().plusMinutes(expiryMinutes));
        tokenRepository.save(t);

        // A one-click link only once the frontend is hosted at a real address.
        String link = isPublicUrl() ? base() + "/forgot-password?id=" + enc(user.getUsername()) + "&code=" + code : null;
        EmailTemplates.Email email = EmailTemplates.passwordResetCode(user.getFullName(), user.getUsername(), code, expiryMinutes, link);
        boolean sent = emailService.sendHtmlEmail(user.getEmail(), email.subject(), email.html(), email.text());

        if (!sent) {
            // Remove the code nobody received, so it doesn't trigger the
            // one-minute cooldown on the user's next try.
            tokenRepository.delete(t);
            auditLogService.logAction("PASSWORD_RESET_EMAIL_FAILED", "Could not email a reset code to " + user.getUsername());
            return new RequestResult(Status.EMAIL_FAILED, masked, 0);
        }
        auditLogService.logAction("PASSWORD_RESET_REQUESTED", "Reset code emailed to " + user.getUsername());
        return new RequestResult(Status.SENT, masked, 0);
    }

    // Checks the code and sets the new password in one step.
    @Transactional(noRollbackFor = RuntimeException.class)
    public void resetPassword(String identifier, String code, String newPassword) {
        UserAccount user = findAccount(identifier)
                .orElseThrow(() -> new RuntimeException("No account found with that username or email."));
        if (!user.isAccountEnabled())
            throw new RuntimeException("This account has been deactivated. Contact Lanka Auto Care.");

        PasswordResetToken t = tokenRepository.findFirstByUserIdAndUsedAtIsNullOrderByCreatedAtDesc(user.getId())
                .filter(PasswordResetToken::isUsable)
                .orElseThrow(() -> new RuntimeException("This code has expired or was already used. Request a new code."));

        String c = code == null ? "" : code.trim();
        if (!c.matches("\\d{6}") || !passwordEncoder.matches(c, t.getTokenHash())) {
            int attempts = (t.getAttempts() == null ? 0 : t.getAttempts()) + 1;
            t.setAttempts(attempts);
            if (attempts >= maxAttempts) t.setUsedAt(LocalDateTime.now());   // burn the code
            tokenRepository.save(t);
            auditLogService.logAction("PASSWORD_RESET_WRONG_CODE", "Wrong reset code for " + user.getUsername() + " (attempt " + attempts + ")");
            int left = maxAttempts - attempts;
            throw new RuntimeException(left > 0
                    ? "Incorrect code. " + left + " attempt" + (left == 1 ? "" : "s") + " left."
                    : "Too many incorrect attempts. Request a new code.");
        }

        String problem = PasswordPolicy.problemWith(newPassword);
        if (problem != null) throw new RuntimeException(problem);

        user.setPassword(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);   // they just chose it themselves
        user.setPasswordChangedAt(LocalDateTime.now());
        userAccountRepository.save(user);

        t.setUsedAt(LocalDateTime.now());
        tokenRepository.save(t);
        invalidateOpenCodes(user.getId());

        auditLogService.logAction("PASSWORD_RESET_COMPLETED", "Password reset with emailed code for " + user.getUsername());
        notifyPasswordChanged(user);
    }

    // Security notice after any password change, so the owner notices if it wasn't them.
    public void notifyPasswordChanged(UserAccount user) {
        EmailTemplates.Email email = EmailTemplates.passwordChanged(user.getFullName(), isPublicUrl() ? base() + "/forgot-password" : null);
        emailService.sendHtmlEmail(user.getEmail(), email.subject(), email.html(), email.text());
    }

    // Links in emails only make sense when the frontend is reachable from
    // the recipient's device — i.e. not localhost.
    public boolean isPublicUrl() {
        try {
            String host = URI.create(base()).getHost();
            return host != null && !host.equalsIgnoreCase("localhost") && !host.startsWith("127.") && !host.equals("0.0.0.0");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private Optional<UserAccount> findAccount(String identifier) {
        if (identifier == null || identifier.isBlank()) return Optional.empty();
        String id = identifier.trim();
        return id.contains("@") ? userAccountRepository.findFirstByEmailIgnoreCase(id) : userAccountRepository.findByUsername(id);
    }

    private void invalidateOpenCodes(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        for (PasswordResetToken open : tokenRepository.findByUserIdAndUsedAtIsNull(userId)) {
            open.setUsedAt(now);
            tokenRepository.save(open);
        }
    }

    // j******n@gmail.com — enough for the user to recognise their address
    // without handing the full address to whoever typed the username.
    static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "your email address";
        String[] parts = email.split("@", 2);
        String local = parts[0];
        String shown = local.length() <= 2 ? local.charAt(0) + "*" : local.charAt(0) + "*".repeat(Math.min(6, local.length() - 2)) + local.charAt(local.length() - 1);
        return shown + "@" + parts[1];
    }

    private String base() {
        return frontendUrl.replaceAll("/+$", "");
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String safe(String s) {
        return s == null ? "" : s.length() > 80 ? s.substring(0, 80) : s;
    }
}
