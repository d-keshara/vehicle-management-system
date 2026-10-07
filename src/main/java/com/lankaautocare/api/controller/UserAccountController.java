package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.LoginRequest;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.UserAccountRepository;
import com.lankaautocare.api.security.JwtUtil;
import com.lankaautocare.api.security.PasswordPolicy;
import com.lankaautocare.api.security.RequestRateLimiter;
import com.lankaautocare.api.security.SignupRules;
import jakarta.servlet.http.HttpServletRequest;
import com.lankaautocare.api.service.AuditLogService;
import com.lankaautocare.api.service.PasswordResetService;
import com.lankaautocare.api.service.UserAccountService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
public class UserAccountController {

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private PasswordResetService passwordResetService;

    public record ChangePasswordRequest(String currentPassword, String newPassword) {}
    @Autowired
    private RequestRateLimiter rateLimiter;

    public record ForgotPasswordRequest(String identifier) {}
    public record ResetPasswordRequest(String identifier, String code, String newPassword) {}

    // --- FORGOT PASSWORD (public) ---

    // Tells the user plainly whether an account was found. That does reveal
    // which usernames/emails exist ("account enumeration"), so it's paired
    // with limits: 10 look-ups per IP per 15 minutes, one code per account
    // per minute, and only a partly hidden email address in the reply.
    @PostMapping("/forgot-password")
    public ResponseEntity<?> forgotPassword(@RequestBody ForgotPasswordRequest request, HttpServletRequest http) {
        if (request.identifier() == null || request.identifier().isBlank())
            return ResponseEntity.badRequest().body(Map.of("status", "INVALID", "message", "Enter your username or email address."));
        if (!rateLimiter.allow("forgot:" + http.getRemoteAddr(), 10, 15 * 60))
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("status", "RATE_LIMITED", "message", "Too many requests. Please wait 15 minutes and try again."));

        PasswordResetService.RequestResult r = passwordResetService.requestReset(request.identifier());
        return switch (r.status()) {
            case SENT -> ResponseEntity.ok(Map.of("status", "SENT", "maskedEmail", r.maskedEmail(),
                    "message", "We sent a 6-digit reset code to " + r.maskedEmail() + "."));
            case NOT_FOUND -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("status", "NOT_FOUND", "message", "No account found with that username or email address."));
            case DEACTIVATED -> ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("status", "DEACTIVATED", "message", "This account has been deactivated. Please contact Lanka Auto Care."));
            case TOO_SOON -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("status", "TOO_SOON", "maskedEmail", r.maskedEmail(), "retryAfterSeconds", r.retryAfterSeconds(),
                            "message", "A code was just sent to " + r.maskedEmail() + ". You can request another in " + r.retryAfterSeconds() + " seconds."));
            case EMAIL_FAILED -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("status", "EMAIL_FAILED", "message", "Your account was found, but the email could not be sent right now. Please try again shortly or contact Lanka Auto Care."));
        };
    }

    @PostMapping("/reset-password")
    public ResponseEntity<?> resetPassword(@RequestBody ResetPasswordRequest request, HttpServletRequest http) {
        if (!rateLimiter.allow("reset:" + http.getRemoteAddr(), 20, 15 * 60))
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body("Too many attempts. Please wait 15 minutes and try again.");
        try {
            passwordResetService.resetPassword(request.identifier(), request.code(), request.newPassword());
            return ResponseEntity.ok("Your password has been reset. You can now sign in.");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // --- PUBLIC AUTHENTICATION ENDPOINTS ---

    @PostMapping("/login")
    public ResponseEntity<?> authenticateUser(@RequestBody LoginRequest loginRequest, HttpServletRequest http) {
        // Slows password guessing: 10 tries per username and 50 per address every 15 minutes.
        String name = loginRequest.getUsername() == null ? "" : loginRequest.getUsername().toLowerCase();
        if (!rateLimiter.allow("login:" + http.getRemoteAddr() + ":" + name, 10, 15 * 60)
                || !rateLimiter.allow("login-ip:" + http.getRemoteAddr(), 50, 15 * 60)) {
            auditLogService.logAction("LOGIN_RATE_LIMITED", "Too many sign-in attempts for username: " + loginRequest.getUsername());
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body("Too many sign-in attempts. Please wait 15 minutes and try again.");
        }
        Optional<UserAccount> user = userAccountRepository.findByUsername(loginRequest.getUsername());

        if (user.isPresent() && passwordEncoder.matches(loginRequest.getPassword(), user.get().getPassword())) {
            UserAccount account = user.get();
            if (!account.isAccountEnabled()) {
                auditLogService.logAction("LOGIN_BLOCKED", "Login attempt on deactivated account: " + account.getUsername());
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body("This account has been deactivated. Contact Lanka Auto Care.");
            }
            account.setLastLoginAt(LocalDateTime.now());
            userAccountRepository.save(account);

            String token = jwtUtil.generateToken(account.getUsername(), account.getRole());

            Map<String, Object> response = new HashMap<>();
            response.put("token", token);
            response.put("username", account.getUsername());
            response.put("role", account.getRole());
            response.put("fullName", account.getFullName());
            // The frontend sends the user straight to "change password" when
            // this is true; the backend blocks everything else until then.
            response.put("mustChangePassword", account.isPasswordChangeRequired());

            auditLogService.logAction("LOGIN_SUCCESS", "User authenticated successfully: " + user.get().getUsername());

            return ResponseEntity.ok(response);
        }

        auditLogService.logAction("LOGIN_FAILED", "Failed login attempt for username: " + loginRequest.getUsername());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid username or password");
    }

    // Lets the sign-up form say "already taken" while the user is still typing.
    @GetMapping("/availability")
    public ResponseEntity<?> availability(@RequestParam(required = false) String username,
                                          @RequestParam(required = false) String email,
                                          HttpServletRequest http) {
        if (!rateLimiter.allow("availability:" + http.getRemoteAddr(), 150, 15 * 60))
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body("Too many checks. Please wait a few minutes.");
        Map<String, Object> result = new HashMap<>();
        if (username != null) result.put("usernameTaken", userAccountRepository.existsByUsername(username));
        if (email != null) result.put("emailTaken", userAccountRepository.existsByEmail(SignupRules.tidyEmail(email)));
        return ResponseEntity.ok(result);
    }

    @PostMapping("/register")
    public ResponseEntity<?> registerStaff(@RequestBody UserAccount userAccount) {
        userAccount.setFullName(SignupRules.tidyName(userAccount.getFullName()));
        userAccount.setEmail(SignupRules.tidyEmail(userAccount.getEmail()));
        String problem = SignupRules.problemWithFullName(userAccount.getFullName());
        if (problem == null) problem = SignupRules.problemWithEmail(userAccount.getEmail());
        if (problem == null) problem = SignupRules.problemWithUsername(userAccount.getUsername());
        if (problem == null) problem = PasswordPolicy.problemWith(userAccount.getPassword());
        if (problem != null) return ResponseEntity.badRequest().body(problem);

        try {
            // This endpoint is public (permitAll), so nothing privileged may
            // come from the request body: it used to save whatever role was
            // sent, letting anyone self-register as SUPER_ADMIN. Public
            // sign-up is always a CUSTOMER; staff roles are granted afterwards
            // through PUT /{id}/role by an admin. Same for the supplier link.
            userAccount.setId(null);
            userAccount.setRole("CUSTOMER");
            userAccount.setSupplierId(null);
            // Nor any account state: a new customer is active, chose their own password, never signed in.
            userAccount.setActive(true);
            userAccount.setMustChangePassword(false);
            userAccount.setLastLoginAt(null);
            userAccount.setPasswordChangedAt(null);
            userAccount.setPassword(passwordEncoder.encode(userAccount.getPassword()));
            UserAccount savedUser = userAccountService.createUserAccount(userAccount);

            auditLogService.logAction("USER_REGISTERED", "Created new account for: " + savedUser.getUsername() + " with role " + savedUser.getRole());

            return ResponseEntity.ok(savedUser);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // --- SIGNED-IN USER (any role) ---

    @GetMapping("/me")
    public ResponseEntity<?> me() {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        return userAccountRepository.findByUsername(username)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    // Every user can change their own password; required after a temporary
    // password was issued (new supplier login or a reset).
    @PostMapping("/change-password")
    public ResponseEntity<?> changePassword(@RequestBody ChangePasswordRequest request) {
        String username = SecurityContextHolder.getContext().getAuthentication().getName();
        UserAccount account = userAccountRepository.findByUsername(username).orElse(null);
        if (account == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();

        if (request.currentPassword() == null || !passwordEncoder.matches(request.currentPassword(), account.getPassword())) {
            auditLogService.logAction("PASSWORD_CHANGE_FAILED", "Wrong current password for " + username);
            return ResponseEntity.badRequest().body("Your current password is incorrect.");
        }
        String problem = PasswordPolicy.problemWith(request.newPassword());
        if (problem != null) return ResponseEntity.badRequest().body(problem);
        if (passwordEncoder.matches(request.newPassword(), account.getPassword()))
            return ResponseEntity.badRequest().body("Choose a password different from your current one.");

        account.setPassword(passwordEncoder.encode(request.newPassword()));
        account.setMustChangePassword(false);
        account.setPasswordChangedAt(LocalDateTime.now());
        userAccountRepository.save(account);
        auditLogService.logAction("PASSWORD_CHANGED", "User " + username + " changed their password.");
        passwordResetService.notifyPasswordChanged(account);
        return ResponseEntity.ok("Password changed.");
    }

    // --- SECURE MANAGEMENT ENDPOINTS ---

    @GetMapping("/all")
    public ResponseEntity<List<UserAccount>> getAllUsers() {
        return ResponseEntity.ok(userAccountService.getAllUsers());
    }

    // Deactivate / reactivate an account (admins). Blocks login and any token
    // the user already holds.
    @PutMapping("/{id}/active")
    @PreAuthorize("hasAnyAuthority('SUPER_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<?> setActive(@PathVariable Long id, @RequestParam boolean active) {
        String requester = SecurityContextHolder.getContext().getAuthentication().getName();
        try {
            UserAccount updated = userAccountService.setActive(id, active, requester);
            auditLogService.logAction(active ? "USER_REACTIVATED" : "USER_DEACTIVATED",
                    (active ? "Reactivated" : "Deactivated") + " account " + updated.getUsername() + ". Authorized by: " + requester);
            return ResponseEntity.ok(updated);
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(e.getMessage());
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PutMapping("/{id}/role")
    @PreAuthorize("hasAnyAuthority('SUPER_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<?> updateUserRole(
            @PathVariable Long id,
            @RequestParam String role,
            @RequestHeader(value = "Authorization", required = false) String tokenHeader) {

        if (tokenHeader == null || !tokenHeader.startsWith("Bearer ")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Missing or malformed Authorization header.");
        }

        try {
            String token = tokenHeader.substring(7);
            String requesterUsername = jwtUtil.extractUsername(token);

            UserAccount updatedUser = userAccountService.promoteOrDemoteUser(id, role, requesterUsername);

            // NEW: Logs the extracted username instead of the ID
            auditLogService.logAction("ROLE_MODIFIED", "Changed role of user: " + updatedUser.getUsername() + " to " + role + ". Authorized by: " + requesterUsername);

            return ResponseEntity.ok(updatedUser);
        } catch (SecurityException e) {
            auditLogService.logAction("ROLE_MODIFY_BLOCKED", "Unauthorized attempt to modify user role ID " + id);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(e.getMessage());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Failed to update role: " + e.getMessage());
        }
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('SUPER_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<?> deleteUser(
            @PathVariable Long id,
            @RequestHeader(value = "Authorization", required = false) String tokenHeader) {

        if (tokenHeader == null || !tokenHeader.startsWith("Bearer ")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Missing or malformed Authorization header.");
        }

        try {
            String token = tokenHeader.substring(7);
            String requesterUsername = jwtUtil.extractUsername(token);

            // NEW: Fetch the user's details before deleting them so we can log their username
            Optional<UserAccount> targetUserOpt = userAccountRepository.findById(id);
            String targetUsername = targetUserOpt.map(UserAccount::getUsername).orElse("Unknown User (ID: " + id + ")");

            userAccountService.deleteUser(id, requesterUsername);

            // NEW: Logs the extracted username instead of the ID
            auditLogService.logAction("USER_DELETED", "Deleted user: " + targetUsername + ". Authorized by: " + requesterUsername);

            return ResponseEntity.ok().body("User successfully deleted.");
        } catch (SecurityException e) {
            auditLogService.logAction("USER_DELETE_BLOCKED", "Unauthorized attempt to delete user ID " + id);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(e.getMessage());
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Failed to delete user: " + e.getMessage());
        }
    }
}