package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.LoginRequest;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.UserAccountRepository;
import com.lankaautocare.api.security.JwtUtil;
import com.lankaautocare.api.service.AuditLogService;
import com.lankaautocare.api.service.UserAccountService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = "*")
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

    // --- PUBLIC AUTHENTICATION ENDPOINTS ---

    @PostMapping("/login")
    public ResponseEntity<?> authenticateUser(@RequestBody LoginRequest loginRequest) {
        Optional<UserAccount> user = userAccountRepository.findByUsername(loginRequest.getUsername());

        if (user.isPresent() && passwordEncoder.matches(loginRequest.getPassword(), user.get().getPassword())) {
            String token = jwtUtil.generateToken(user.get().getUsername(), user.get().getRole());

            Map<String, Object> response = new HashMap<>();
            response.put("token", token);
            response.put("username", user.get().getUsername());
            response.put("role", user.get().getRole());
            response.put("fullName", user.get().getFullName());

            auditLogService.logAction("LOGIN_SUCCESS", "User authenticated successfully: " + user.get().getUsername());

            return ResponseEntity.ok(response);
        }

        auditLogService.logAction("LOGIN_FAILED", "Failed login attempt for username: " + loginRequest.getUsername());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid username or password");
    }

    @PostMapping("/register")
    public ResponseEntity<?> registerStaff(@RequestBody UserAccount userAccount) {
        try {
            userAccount.setPassword(passwordEncoder.encode(userAccount.getPassword()));
            UserAccount savedUser = userAccountService.createUserAccount(userAccount);

            auditLogService.logAction("USER_REGISTERED", "Created new account for: " + savedUser.getUsername() + " with role " + savedUser.getRole());

            return ResponseEntity.ok(savedUser);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // --- SECURE MANAGEMENT ENDPOINTS ---

    @GetMapping("/all")
    public ResponseEntity<List<UserAccount>> getAllUsers() {
        return ResponseEntity.ok(userAccountService.getAllUsers());
    }

    @PutMapping("/{id}/role")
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
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Failed to update role: " + e.getMessage());
        }
    }

    @DeleteMapping("/{id}")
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
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Failed to delete user: " + e.getMessage());
        }
    }
}