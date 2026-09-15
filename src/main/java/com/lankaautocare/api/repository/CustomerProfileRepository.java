package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.CustomerProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface CustomerProfileRepository extends JpaRepository<CustomerProfile, Long> {

    boolean existsByEmail(String email);

}