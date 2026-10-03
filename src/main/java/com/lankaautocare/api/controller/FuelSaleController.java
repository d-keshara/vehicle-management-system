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
    public record SellRequest(String fuelType, Integer pumpNumber, Double litersPumped, String paymentMethod, String vehicleRegNo, String fuelPassCode,
                              Boolean nationalConfirmed, String nationalReference) {}
    public record VoidRequest(String reason) {}

    // ATTENDANTS CAN SELL (pump is taken from their open shift)
    @PostMapping("/sell")
    @PreAuthorize("hasAnyAuthority('FUEL_ATTENDANT', 'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN')")
    public ResponseEntity<?> recordSale(@RequestBody SellRequest request) {
        try {
            FuelSale completedSale = fuelSaleService.processFuelSale(
                    request.fuelType(), request.pumpNumber(), request.litersPumped(), request.paymentMethod(), request.vehicleRegNo(), request.fuelPassCode(),
                    Boolean.TRUE.equals(request.nationalConfirmed()), request.nationalReference());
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

    // A customer's own fuel purchases (sales recorded against their vehicle).
    @GetMapping("/my")
    @PreAuthorize("hasAuthority('CUSTOMER')")
    public ResponseEntity<?> mySales() {
        return ResponseEntity.ok(fuelSaleService.mySales(SecurityContextHolder.getContext().getAuthentication().getName()));
    }

    // Receipt PDF for one sale.
    @GetMapping("/{saleId}/receipt")
    @PreAuthorize("hasAnyAuthority('CUSTOMER', 'FUEL_STATION_SUPERVISOR', 'SUPER_ADMIN', 'SYSTEM_ADMIN', 'EXECUTIVE_OWNER', 'ACCOUNTS_FINANCE_OFFICER', 'FUEL_ATTENDANT')")
    public ResponseEntity<?> receipt(@PathVariable Long saleId) {
        try {
            byte[] pdf = fuelSaleService.receiptPdf(saleId, SecurityContextHolder.getContext().getAuthentication());
            return ResponseEntity.ok()
                    .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                    .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"fuel-receipt-" + saleId + ".pdf\"")
                    .body(pdf);
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(e.getMessage());
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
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
