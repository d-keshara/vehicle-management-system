package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.ServicePackage;
import com.lankaautocare.api.service.ServicePackageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.function.Supplier;

@RestController
@RequestMapping("/api/service-packages")
public class ServicePackageController {

    private static final String MANAGERS = "'SERVICE_CENTER_MANAGER', 'SUPER_ADMIN', 'SYSTEM_ADMIN'";

    @Autowired
    private ServicePackageService packageService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Bookable packages — public (the home page shows them to visitors).
    @GetMapping
    @PreAuthorize("permitAll()")
    public ResponseEntity<?> active() {
        return run(packageService::active);
    }

    // Every package including retired ones, for the manager's catalogue.
    @GetMapping("/all")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ", 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> all() {
        return run(packageService::all);
    }

    @PostMapping
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> create(@RequestBody ServicePackage input) {
        return run(() -> packageService.create(input));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody ServicePackage input) {
        return run(() -> packageService.update(id, input));
    }

    @PutMapping("/{id}/active")
    @PreAuthorize("hasAnyAuthority(" + MANAGERS + ")")
    public ResponseEntity<?> setActive(@PathVariable Long id, @RequestParam boolean value) {
        return run(() -> packageService.setActive(id, value));
    }
}
