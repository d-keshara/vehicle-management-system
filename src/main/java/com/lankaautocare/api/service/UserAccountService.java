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
        requireAdmin(requesterRole);

        UserAccount targetUser = userAccountRepository.findById(targetUserId)
                .orElseThrow(() -> new RuntimeException("Target user not found."));

        // RULE 0: Supplier logins belong to a supplier company and are created
        // (with a temporary password) from the Suppliers screen. Turning a
        // staff/customer account into a supplier here — or a supplier's
        // external login into staff — would bypass that.
        if ("SUPPLIER".equals(newRole) || "SUPPLIER".equals(targetUser.getRole())) {
            throw new SecurityException("Supplier logins are created and managed from the Suppliers screen, not by changing roles.");
        }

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
        // A login that stops being a SUPPLIER must lose access to its
        // supplier company's orders and statement.
        if (!"SUPPLIER".equals(newRole)) {
            targetUser.setSupplierId(null);
        }
        return userAccountRepository.save(targetUser);
    }

    public void deleteUser(Long targetUserId, String requesterUsername) {
        UserAccount requester = userAccountRepository.findByUsername(requesterUsername)
                .orElseThrow(() -> new SecurityException("Requester not found in database."));

        String requesterRole = requester.getRole();
        requireAdmin(requesterRole);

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

    public UserAccount setActive(Long targetUserId, boolean active, String requesterUsername) {
        UserAccount requester = userAccountRepository.findByUsername(requesterUsername)
                .orElseThrow(() -> new SecurityException("Requester not found in database."));
        requireAdmin(requester.getRole());

        UserAccount target = userAccountRepository.findById(targetUserId)
                .orElseThrow(() -> new RuntimeException("Target user not found."));
        if (target.getUsername().equalsIgnoreCase(requesterUsername))
            throw new SecurityException("You cannot deactivate your own account.");
        if (target.getRole().equals("SUPER_ADMIN") || target.getRole().equals("EXECUTIVE_OWNER"))
            throw new SecurityException("Top-level accounts cannot be deactivated.");
        if (requester.getRole().equals("SYSTEM_ADMIN") && target.getRole().equals("SYSTEM_ADMIN"))
            throw new SecurityException("Only a Super Admin can deactivate an Admin account.");

        target.setActive(active);
        return userAccountRepository.save(target);
    }

    // These endpoints used to check only *which* admin was acting — never
    // that the requester was an admin at all, so any signed-in user
    // (a customer included) could change roles or delete accounts.
    private static void requireAdmin(String role) {
        if (!"SUPER_ADMIN".equals(role) && !"SYSTEM_ADMIN".equals(role))
            throw new SecurityException("Action Blocked: Only administrators can manage user accounts.");
    }
}