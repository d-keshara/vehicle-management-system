package com.lankaautocare.api.controller;

import com.lankaautocare.api.config.ApiExceptionHandler;
import com.lankaautocare.api.service.WarrantyService;
import com.lankaautocare.api.service.WarrantyService.ClaimRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.function.Supplier;

@RestController
@RequestMapping("/api/warranty")
public class WarrantyController {

    private static final String READERS = "'ACCOUNTS_FINANCE_OFFICER', 'INVENTORY_MANAGER', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER'";
    private static final String HANDLERS = "'ACCOUNTS_FINANCE_OFFICER', 'INVENTORY_MANAGER', 'SUPER_ADMIN'";

    @Autowired
    private WarrantyService warrantyService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        } catch (RuntimeException e) {
            return ApiExceptionHandler.toResponse(e);
        }
    }

    @GetMapping("/check")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> check(@RequestParam String invoice, @RequestParam String partCode) {
        return run(() -> warrantyService.check(invoice, partCode));
    }

    @GetMapping("/claims")
    @PreAuthorize("hasAnyAuthority(" + READERS + ")")
    public ResponseEntity<?> claims() {
        return run(warrantyService::claims);
    }

    @PostMapping("/claims")
    @PreAuthorize("hasAnyAuthority(" + HANDLERS + ")")
    public ResponseEntity<?> claim(@RequestBody ClaimRequest request) {
        return run(() -> warrantyService.claim(request));
    }
}
