package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.UserAccountRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class UserAccountService {

    @Autowired
    private UserAccountRepository userAccountRepository;

    // Create a new staff account with validation
    public UserAccount createUserAccount(UserAccount userAccount) {

        // 1. Check if the email already exists
        if (userAccountRepository.existsByEmail(userAccount.getEmail())) {
            throw new RuntimeException("Error: This email is already registered.");
        }

        // 2. Check if the username already exists
        if (userAccountRepository.existsByUsername(userAccount.getUsername())) {
            throw new RuntimeException("Error: This username is already taken.");
        }

        // 3. Save the new account if all checks pass
        return userAccountRepository.save(userAccount);
    }

    // Fetch all staff accounts
    public List<UserAccount> getAllUsers() {
        return userAccountRepository.findAll();
    }
}