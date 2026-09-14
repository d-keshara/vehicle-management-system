package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.service.UserAccountService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/users")
@CrossOrigin(origins = "*")
public class UserAccountController {

    @Autowired
    private UserAccountService userAccountService;

    // 1. CREATE: Add a new user
    @PostMapping
    public ResponseEntity<UserAccount> createUserAccount(@RequestBody UserAccount userAccount) {
        UserAccount savedUser = userAccountService.createUserAccount(userAccount);
        return ResponseEntity.ok(savedUser);
    }

    // 2. READ: Get all users
    @GetMapping
    public ResponseEntity<List<UserAccount>> getAllUsers() {
        return ResponseEntity.ok(userAccountService.getAllUsers());
    }
}