package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.AuditLog;
import com.lankaautocare.api.repository.AuditLogRepository;
import com.lankaautocare.api.service.AuditLogService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/audit")
public class AuditLogController {

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditLogService auditLogService;

    @GetMapping
    @PreAuthorize("hasAnyAuthority('SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<AuditLog>> getAuditLogs() {
        // Returns the newest logs first
        return ResponseEntity.ok(auditLogRepository.findAllByOrderByTimestampDesc());
    }

    // Destroying audit history is the most sensitive action in the system, so it is
    // limited to the two admin roles. The old check only looked for a "Bearer" header,
    // which let any signed-in user (even a customer) wipe the log.
    @DeleteMapping("/purge")
    @PreAuthorize("hasAnyAuthority('SUPER_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<?> purgeLogs(@RequestParam int days) {
        if (days < 0) {
            return ResponseEntity.badRequest().body("Days to keep cannot be negative.");
        }

        try {
            auditLogService.manualPurgeOldLogs(days);
            return ResponseEntity.ok().body("Logs successfully purged.");
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Failed to purge logs: " + e.getMessage());
        }
    }
}
