package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    List<AuditLog> findAllByOrderByTimestampDesc();

    List<AuditLog> findTop15ByPerformedByOrderByTimestampDesc(String performedBy);

    // NEW: Tells the database to delete logs before a given date
    @Transactional
    void deleteByTimestampBefore(LocalDateTime cutoffDate);
}