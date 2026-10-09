package com.lankaautocare.api.config;

import com.lankaautocare.api.entity.UserAccount;
import com.lankaautocare.api.repository.UserAccountRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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

    // Starting passwords, used only when the account doesn't exist yet. The hosted
    // server sets its own through SEED_ROOT_PASSWORD / SEED_OWNER_PASSWORD, since
    // these defaults are visible in the source code.
    @Value("${SEED_ROOT_PASSWORD:RootSecure123!}")
    private String rootPassword;

    @Value("${SEED_OWNER_PASSWORD:OwnerSecure123!}")
    private String ownerPassword;

    @Override
    public void run(String... args) throws Exception {
        // 1. Seed Hidden Root Super Admin
        Optional<UserAccount> superAdminOpt = userAccountRepository.findByUsername("root_admin");
        if (superAdminOpt.isEmpty()) {
            UserAccount superAdmin = new UserAccount();
            superAdmin.setUsername("root_admin");
            superAdmin.setFullName("System Root Authority");
            superAdmin.setEmail("root@lankaautocare.com");
            superAdmin.setPassword(passwordEncoder.encode(rootPassword));
            superAdmin.setRole("SUPER_ADMIN");
            userAccountRepository.save(superAdmin);
            System.out.println("✅ ROOT ACCOUNT CREATED: Username: root_admin | Role: SUPER_ADMIN");
        }

        // 2. Seed Executive Owner (Read-Only Oversight)
        Optional<UserAccount> ownerOpt = userAccountRepository.findByUsername("executive");
        if (ownerOpt.isEmpty()) {
            UserAccount owner = new UserAccount();
            owner.setUsername("executive");
            owner.setFullName("Executive Owner");
            owner.setEmail("owner@lankaautocare.com");
            owner.setPassword(passwordEncoder.encode(ownerPassword));
            owner.setRole("EXECUTIVE_OWNER");
            userAccountRepository.save(owner);
            System.out.println("✅ OVERSIGHT ACCOUNT CREATED: Username: executive | Role: EXECUTIVE_OWNER");
        }
    }
}