package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.LoginRequest;
import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.UserAccountRepository;
import com.lankaautocare.api.security.JwtUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = "*")
public class UserAccountController {

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private PasswordEncoder passwordEncoder;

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

    // Secure Staff Registration (Hashes password before saving)
    @PostMapping("/register")
    public ResponseEntity<UserAccount> registerStaff(@RequestBody UserAccount userAccount) {
        // Hash the plain-text password before saving it to MySQL
        userAccount.setPassword(passwordEncoder.encode(userAccount.getPassword()));
        return ResponseEntity.ok(userAccountRepository.save(userAccount));
    }
}