package com.lankaautocare.api.controller;

import com.lankaautocare.api.config.ApiExceptionHandler;
import com.lankaautocare.api.service.FuelPassService;
import com.lankaautocare.api.service.FuelPassService.IssueRequest;
import com.lankaautocare.api.service.quota.FuelQuotaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

// Fuel rewards cards (QR): scanned at the pump by attendants to earn loyalty points,
// issued and suspended by the fuel supervisor, and held by customers for their own vehicle.
@RestController
@RequestMapping("/api/fuel-pass")
public class FuelPassController {

    private static final String FORECOURT = "'FUEL_ATTENDANT', 'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN'";
    private static final String MANAGERS = "'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN'";
    private static final String READERS = "'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER'";

    @Autowired
    private FuelPassService fuelPassService;

    @Autowired
    private FuelQuotaService fuelQuotaService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        } catch (RuntimeException e) {
            return ApiExceptionHandler.toResponse(e);
        }
    }

    private static String currentUser() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    // Points per litre, and whether a National Fuel Pass deduction is required at the pump.
    @GetMapping("/settings")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<?> settings() {
        return run(() -> {
            Map<String, Object> out = new LinkedHashMap<>(fuelQuotaService.settings());
            out.putAll(fuelPassService.settings());
            return out;
        });
    }

    // What the attendant sees after scanning: vehicle and who earns the points.
    @GetMapping("/lookup")
    @PreAuthorize("hasAnyAuthority(" + FORECOURT + ")")
    public ResponseEntity<?> lookup(@RequestParam String code) {
        return run(() -> fuelPassService.lookup(code));
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> all() {
        return run(fuelPassService::all);
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> issue(@RequestBody IssueRequest request) {
        return run(() -> fuelPassService.issue(request));
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> setStatus(@PathVariable Long id, @RequestParam boolean active) {
        return run(() -> fuelPassService.setStatus(id, active));
    }

    @GetMapping("/my")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> mine() {
        return run(() -> fuelPassService.mine(currentUser()));
    }

    @PostMapping("/my")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> issueMine() {
        return run(() -> fuelPassService.issueMine(currentUser()));
    }
}
