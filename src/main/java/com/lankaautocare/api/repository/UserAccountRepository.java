package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.UserAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {
    Optional<UserAccount> findByUsername(String username);

    List<UserAccount> findByRoleIgnoreCase(String role);

    Optional<UserAccount> findFirstByEmailIgnoreCase(String email);

    List<UserAccount> findBySupplierId(Long supplierId);

    boolean existsByEmail(String email);
    boolean existsByUsername(String username);
}