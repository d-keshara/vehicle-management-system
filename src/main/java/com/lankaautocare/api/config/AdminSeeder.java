package com.lankaautocare.api.config;

import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.UserAccountRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class AdminSeeder implements CommandLineRunner {

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Override
    public void run(String... args) throws Exception {
        Optional<UserAccount> superAdminOpt = userAccountRepository.findByUsername("superadmin");

        if (superAdminOpt.isEmpty()) {
            // Create root super admin if completely missing
            UserAccount superAdmin = new UserAccount();
            superAdmin.setUsername("superadmin");
            superAdmin.setFullName("Master System Administrator");
            superAdmin.setEmail("superadmin@lankaautocare.com");
            superAdmin.setPassword(passwordEncoder.encode("admin123"));
            superAdmin.setRole("SUPER_ADMIN"); // NEW CUSTOM ROLE

            userAccountRepository.save(superAdmin);
            System.out.println("✅ ROOT ACCOUNT CREATED: Username: superadmin | Role: SUPER_ADMIN");
        } else {
            // Force role back to SUPER_ADMIN just in case someone tried to demote them
            UserAccount admin = superAdminOpt.get();
            if (!"SUPER_ADMIN".equals(admin.getRole())) {
                admin.setRole("SUPER_ADMIN");
                userAccountRepository.save(admin);
                System.out.println("🔒 ROOT SUPER_ADMIN PRIVILEGES RESTORED.");
            }
        }
    }
}