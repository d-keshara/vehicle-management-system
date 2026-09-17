package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.RmaRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RmaRequestRepository extends JpaRepository<RmaRequest, Long> {
}