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

    // Create a new staff account
    public UserAccount createUserAccount(UserAccount userAccount) {
        return userAccountRepository.save(userAccount);
    }

    // Fetch all staff accounts
    public List<UserAccount> getAllUsers() {
        return userAccountRepository.findAll();
    }
}