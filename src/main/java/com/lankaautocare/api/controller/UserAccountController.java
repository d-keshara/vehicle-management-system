package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.LoginRequest;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.UserAccountRepository;
import com.lankaautocare.api.security.JwtUtil;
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

    // NEW: Inject the service layer to enforce data integrity rules
    @Autowired
    private UserAccountService userAccountService;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private PasswordEncoder passwordEncoder;

    // GET ALL USERS FOR THE ADMIN DASHBOARD
    @GetMapping("/all")
    public ResponseEntity<List<UserAccount>> getAllUsers() {
        return ResponseEntity.ok(userAccountService.getAllUsers());
    }

    // UPDATE USER ROLE (Admin Only - With Super Admin Protection)
    @PutMapping("/{id}/role")
    public ResponseEntity<?> updateUserRole(@PathVariable Long id, @RequestParam String role) {
        Optional<UserAccount> userOpt = userAccountRepository.findById(id);
        if (userOpt.isPresent()) {
            UserAccount user = userOpt.get();

            // PROTECT THE ROOT SUPER ADMIN FROM BEING DEMOTED
            if ("superadmin".equals(user.getUsername()) && !"SUPER_ADMIN".equals(role)) {
                return ResponseEntity.badRequest().body("Security Error: The root Super Admin role cannot be changed.");
            }

            user.setRole(role);
            return ResponseEntity.ok(userAccountRepository.save(user));
        }
        return ResponseEntity.badRequest().body("User not found.");
    }

    // SPRINT 1: Secure Staff Login
    @PostMapping("/login")
    public ResponseEntity<?> authenticateUser(@RequestBody LoginRequest loginRequest) {
        Optional<UserAccount> user = userAccountRepository.findByUsername(loginRequest.getUsername());

        // Use BCrypt to verify the raw password against the hashed password in the database
        if (user.isPresent() && passwordEncoder.matches(loginRequest.getPassword(), user.get().getPassword())) {

            String token = jwtUtil.generateToken(user.get().getUsername(), user.get().getRole());

            Map<String, Object> response = new HashMap<>();
            response.put("token", token);
            response.put("username", user.get().getUsername());
            response.put("role", user.get().getRole());
            response.put("fullName", user.get().getFullName());

            return ResponseEntity.ok(response);
        }

        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid username or password");
    }

    // Secure Staff Registration (Hashes password and uses Service validation)
    @PostMapping("/register")
    public ResponseEntity<?> registerStaff(@RequestBody UserAccount userAccount) {
        try {
            // 1. Hash the plain-text password before saving it to MySQL
            userAccount.setPassword(passwordEncoder.encode(userAccount.getPassword()));

            // 2. Save using the SERVICE, not the repository, so our duplicate checks run
            UserAccount savedUser = userAccountService.createUserAccount(userAccount);

            // 3. Return the successfully saved user
            return ResponseEntity.ok(savedUser);

        } catch (RuntimeException e) {
            // 4. Catch the "Email already registered" error and send it back to Next.js cleanly
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}