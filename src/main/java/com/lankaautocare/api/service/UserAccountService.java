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

    // --- STANDARD REGISTRATION LOGIC ---
    public UserAccount createUserAccount(UserAccount userAccount) {
        if (userAccountRepository.existsByEmail(userAccount.getEmail())) {
            throw new RuntimeException("Error: This email is already registered.");
        }
        if (userAccountRepository.existsByUsername(userAccount.getUsername())) {
            throw new RuntimeException("Error: This username is already taken.");
        }
        return userAccountRepository.save(userAccount);
    }

    public List<UserAccount> getAllUsers() {
        return userAccountRepository.findAll();
    }

    // --- NEW ENTERPRISE RBAC LOGIC ---

    public UserAccount promoteOrDemoteUser(Long targetUserId, String newRole, String requesterUsername) {
        // Query the live database to prevent stale JWT bypasses
        UserAccount requester = userAccountRepository.findByUsername(requesterUsername)
                .orElseThrow(() -> new SecurityException("Requester not found in database."));

        String requesterRole = requester.getRole();

        UserAccount targetUser = userAccountRepository.findById(targetUserId)
                .orElseThrow(() -> new RuntimeException("Target user not found."));

        // RULE 1: Self-Action Safeguard
        if (targetUser.getUsername().equalsIgnoreCase(requesterUsername)) {
            throw new SecurityException("Action Blocked: You cannot modify your own role.");
        }

        // RULE 2: Root & Owner Protection
        if (targetUser.getRole().equals("SUPER_ADMIN") || targetUser.getRole().equals("EXECUTIVE_OWNER")) {
            throw new SecurityException("Action Blocked: Top-level executive accounts cannot be modified.");
        }

        // RULE 3: Strict System Admin Constraints
        if (requesterRole.equals("SYSTEM_ADMIN")) {
            // Cannot grant top-tier authority
            if (newRole.equals("SUPER_ADMIN") || newRole.equals("SYSTEM_ADMIN") || newRole.equals("EXECUTIVE_OWNER")) {
                throw new SecurityException("Action Blocked: Privilege Escalation. Only a Super Admin can assign this role.");
            }
            // Cannot modify existing System Admins
            if (targetUser.getRole().equals("SYSTEM_ADMIN")) {
                throw new SecurityException("Action Blocked: Only a Super Admin can modify another Admin's access.");
            }
        }

        targetUser.setRole(newRole);
        return userAccountRepository.save(targetUser);
    }

    public void deleteUser(Long targetUserId, String requesterUsername) {
        UserAccount requester = userAccountRepository.findByUsername(requesterUsername)
                .orElseThrow(() -> new SecurityException("Requester not found in database."));

        String requesterRole = requester.getRole();

        UserAccount targetUser = userAccountRepository.findById(targetUserId)
                .orElseThrow(() -> new RuntimeException("Target user not found."));

        if (targetUser.getUsername().equalsIgnoreCase(requesterUsername)) {
            throw new SecurityException("Action Blocked: You cannot delete your own account.");
        }

        if (targetUser.getRole().equals("SUPER_ADMIN") || targetUser.getRole().equals("EXECUTIVE_OWNER")) {
            throw new SecurityException("Action Blocked: Top-level accounts cannot be deleted.");
        }

        if (requesterRole.equals("SYSTEM_ADMIN") && targetUser.getRole().equals("SYSTEM_ADMIN")) {
            throw new SecurityException("Action Blocked: Only a Super Admin can delete an Admin account.");
        }

        userAccountRepository.delete(targetUser);
    }
}