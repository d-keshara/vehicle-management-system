package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.AuditLog;
import com.lankaautocare.api.repository.AuditLogRepository;
import com.lankaautocare.api.service.AuditLogService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/audit")
@CrossOrigin(origins = "*")
public class AuditLogController {

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditLogService auditLogService;

    @GetMapping
    public ResponseEntity<List<AuditLog>> getAuditLogs() {
        // Returns the newest logs first
        return ResponseEntity.ok(auditLogRepository.findAllByOrderByTimestampDesc());
    }

    @DeleteMapping("/purge")
    public ResponseEntity<?> purgeLogs(
            @RequestParam int days,
            @RequestHeader(value = "Authorization", required = false) String tokenHeader) {

        if (tokenHeader == null || !tokenHeader.startsWith("Bearer ")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Unauthorized access");
        }

        try {
            auditLogService.manualPurgeOldLogs(days);
            return ResponseEntity.ok().body("Logs successfully purged.");
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Failed to purge logs: " + e.getMessage());
        }
    }
}