package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.LoyaltySettings;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface LoyaltySettingsRepository extends JpaRepository<LoyaltySettings, Long> {
}
