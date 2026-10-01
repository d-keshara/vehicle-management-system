package com.lankaautocare.api.controller;

import com.lankaautocare.api.config.ApiExceptionHandler;
import com.lankaautocare.api.service.ProfileService;
import com.lankaautocare.api.service.ProfileService.UpdateRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.function.Supplier;

// Profile pages. Everyone can read and update their own; administrators and
// the owner can open anyone's (read-only).
@RestController
@RequestMapping("/api/profile")
public class ProfileController {

    @Autowired
    private ProfileService profileService;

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

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<?> mine() {
        return run(() -> profileService.view(currentUser()));
    }

    @PutMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<?> updateMine(@RequestBody UpdateRequest request) {
        return run(() -> profileService.update(currentUser(), request));
    }

    @GetMapping("/{username}")
    @PreAuthorize("hasAnyAuthority('SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<?> ofUser(@PathVariable String username) {
        return run(() -> profileService.view(username));
    }
}
