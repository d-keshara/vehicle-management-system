package com.lankaautocare.api.controller;

import com.lankaautocare.api.service.ai.AiService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    @Autowired
    private AiService aiService;

    // Whether AI features are running, and on which provider and model.
    @GetMapping("/status")
    @PreAuthorize("hasAnyAuthority('SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<Map<String, Object>> status() {
        return ResponseEntity.ok(aiService.status());
    }
}
