package com.lankaautocare.api.controller;

import com.lankaautocare.api.config.ApiExceptionHandler;
import com.lankaautocare.api.service.PaymentGatewayService;
import com.lankaautocare.api.service.PaymentGatewayService.CheckoutRequest;
import com.lankaautocare.api.service.PaymentGatewayService.PayRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.function.Supplier;

// Demo payment gateway: a customer starts a checkout for one of their bills,
// then the gateway page reads the session, pays or cancels it. Each session
// belongs to the customer who created it (checked in PaymentGatewayService).
@RestController
@RequestMapping("/api")
@PreAuthorize("hasAuthority('CUSTOMER')")
public class PaymentGatewayController {

    @Autowired
    private PaymentGatewayService gatewayService;

    private static ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        } catch (RuntimeException e) {
            return ApiExceptionHandler.toResponse(e);
        }
    }

    @PostMapping("/invoices/{id}/checkout")
    public ResponseEntity<?> checkout(@PathVariable Long id, @RequestBody CheckoutRequest request) {
        return run(() -> gatewayService.createSession(id, request));
    }

    @GetMapping("/gateway/sessions/{token}")
    public ResponseEntity<?> session(@PathVariable String token) {
        return run(() -> gatewayService.view(token));
    }

    @PostMapping("/gateway/sessions/{token}/pay")
    public ResponseEntity<?> pay(@PathVariable String token, @RequestBody PayRequest request) {
        return run(() -> gatewayService.pay(token, request));
    }

    @PostMapping("/gateway/sessions/{token}/cancel")
    public ResponseEntity<?> cancel(@PathVariable String token) {
        return run(() -> gatewayService.cancel(token));
    }
}
