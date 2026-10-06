package com.lankaautocare.api.controller;

import com.lankaautocare.api.service.insight.AttendantAnomalyService;
import com.lankaautocare.api.service.insight.DailyBriefService;
import com.lankaautocare.api.service.insight.StockForecastService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/insights")
public class InsightController {

    @Autowired
    private StockForecastService stockForecastService;

    @Autowired
    private AttendantAnomalyService attendantAnomalyService;

    @Autowired
    private DailyBriefService dailyBriefService;

    // When each active spare part will run out and the last day to reorder it.
    @GetMapping("/parts-forecast")
    @PreAuthorize("hasAnyAuthority('INVENTORY_MANAGER', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<StockForecastService.Forecast>> partsForecast() {
        return ResponseEntity.ok(stockForecastService.parts());
    }

    // The same for each fuel tank.
    @GetMapping("/fuel-forecast")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<StockForecastService.Forecast>> fuelForecast() {
        return ResponseEntity.ok(stockForecastService.fuel());
    }

    // Attendants whose voids, cash shortages or unrecorded litres stand out (also shown in Finance's risk alerts).
    @GetMapping("/attendants")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<AttendantAnomalyService.Finding>> attendants() {
        return ResponseEntity.ok(attendantAnomalyService.findings());
    }

    // The records behind an attendant's findings, for the review page the risk alerts link to.
    @GetMapping("/attendants/{name}/evidence")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> attendantEvidence(@PathVariable String name) {
        return ResponseEntity.ok(attendantAnomalyService.evidence(name.trim()));
    }

    // The owner's plain-words note for a day (yesterday unless a date is given).
    @GetMapping("/daily-brief")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'EXECUTIVE_OWNER', 'SUPER_ADMIN', 'SYSTEM_ADMIN')")
    public ResponseEntity<?> dailyBrief(@RequestParam(required = false) String date) {
        LocalDate today = LocalDate.now();
        LocalDate day;
        try {
            day = date == null || date.isBlank() ? today.minusDays(1) : LocalDate.parse(date);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Date must look like 2026-10-03.");
        }
        if (day.isAfter(today) || day.isBefore(today.minusDays(90)))
            return ResponseEntity.badRequest().body("Pick a day within the last 90 days.");
        return ResponseEntity.ok(dailyBriefService.brief(day));
    }
}
