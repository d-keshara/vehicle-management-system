package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.AuditLog;
import com.lankaautocare.api.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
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
}