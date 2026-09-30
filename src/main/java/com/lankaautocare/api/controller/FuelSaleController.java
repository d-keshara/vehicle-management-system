package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.PageResponse;
import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.service.FuelSaleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

// CORS is handled globally by SecurityConfig's CorsConfigurationSource.
@RestController
@RequestMapping("/api/fuel")
public class FuelSaleController {

    @Autowired
    private FuelSaleService fuelSaleService;

    // Only these fields are accepted from the client. Binding the
    // FuelSale entity directly let a caller send an existing saleId and
    // overwrite that record, or set its own attendant/total.
    public record SellRequest(String fuelType, Integer pumpNumber, Double litersPumped, String paymentMethod) {}
    public record VoidRequest(String reason) {}

    // ATTENDANTS CAN SELL (pump is taken from their open shift)
    @PostMapping("/sell")
    @PreAuthorize("hasAnyAuthority('FUEL_ATTENDANT', 'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> recordSale(@RequestBody SellRequest request) {
        try {
            FuelSale completedSale = fuelSaleService.processFuelSale(
                    request.fuelType(), request.pumpNumber(), request.litersPumped(), request.paymentMethod());
            return ResponseEntity.ok(completedSale);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Paged, newest first. Attendants receive only their own sales;
    // management gets the ledger.
    @GetMapping
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'EXECUTIVE_OWNER', 'ACCOUNTS_FINANCE_OFFICER', 'FUEL_ATTENDANT')")
    public ResponseEntity<PageResponse<FuelSale>> getSales(@RequestParam(defaultValue = "0") int page,
                                                           @RequestParam(defaultValue = "25") int size) {
        return ResponseEntity.ok(PageResponse.from(
                fuelSaleService.getSalesPage(SecurityContextHolder.getContext().getAuthentication(), page, size)));
    }

    // Today's revenue / liters / transaction count (own sales for attendants).
    @GetMapping("/summary")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'EXECUTIVE_OWNER', 'ACCOUNTS_FINANCE_OFFICER', 'FUEL_ATTENDANT')")
    public ResponseEntity<Map<String, Object>> getTodaySummary() {
        return ResponseEntity.ok(fuelSaleService.getTodaySummary(SecurityContextHolder.getContext().getAuthentication()));
    }

    // Replaces the old DELETE: the sale is marked VOIDED, not removed.
    @PostMapping("/{saleId}/void")
    @PreAuthorize("hasAnyAuthority('FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> voidSale(@PathVariable Long saleId, @RequestBody VoidRequest request) {
        try {
            return ResponseEntity.ok(fuelSaleService.voidFuelSale(saleId, request.reason()));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}
