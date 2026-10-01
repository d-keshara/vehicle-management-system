package com.lankaautocare.api.controller;

import com.lankaautocare.api.service.AnalyticsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    @Autowired
    private AnalyticsService analyticsService;

    // Money received per hour today, for the finance dashboard's intraday chart:
    // workshop bill payments, counter sales and fuel sales, each at the time it came in.
    @GetMapping("/intraday-cashflow")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<Map<String, Object>>> getIntradayCashflow() {
        return ResponseEntity.ok(analyticsService.intradayCashflow());
    }

    // Everything the executive dashboard shows, computed from live records.
    @GetMapping("/executive-summary")
    @PreAuthorize("hasAnyAuthority('EXECUTIVE_OWNER', 'SUPER_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<Map<String, Object>> getExecutiveSummary() {
        return ResponseEntity.ok(analyticsService.executiveSummary());
    }
}
