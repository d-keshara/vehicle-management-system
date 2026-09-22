package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.AuditLog;
import com.lankaautocare.api.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;

    public void logAction(String action, String description) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String username = (auth != null && auth.isAuthenticated() && !auth.getName().equals("anonymousUser"))
                ? auth.getName()
                : "SYSTEM_AUTO";

        AuditLog log = new AuditLog();
        log.setAction(action);
        log.setDescription(description);
        log.setPerformedBy(username);
        log.setTimestamp(LocalDateTime.now());

        auditLogRepository.save(log);
    }

    // --- ENTERPRISE AUTO-CLEANUP JOB ---

    // Runs automatically at 12:00 AM every day
    @Scheduled(cron = "0 0 0 * * ?")
    public void cleanupOldAuditLogs() {
        // Calculate the exact date 1 month (30 days) ago
        LocalDateTime oneMonthAgo = LocalDateTime.now().minusDays(30);

        // Wipe the old logs
        auditLogRepository.deleteByTimestampBefore(oneMonthAgo);

        // Log the fact that the system just cleaned itself up!
        logAction("SYSTEM_MAINTENANCE", "Auto-deleted audit logs older than 30 days.");

        System.out.println("Audit Log Cleanup Executed at: " + LocalDateTime.now());
    }
    // --- MANUAL EMERGENCY PURGE ---
    public void manualPurgeOldLogs(int daysToKeep) {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(daysToKeep);

        // 1. Delete the old logs
        auditLogRepository.deleteByTimestampBefore(cutoff);

        // 2. CRITICAL: Instantly record the destruction so the Admin cannot hide the fact they did this.
        // Because this gets stamped with NOW(), it survives the purge.
        logAction("MANUAL_PURGE", "Emergency purge executed. Destroyed all records older than " + daysToKeep + " days.");
    }
}