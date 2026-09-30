package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.FuelSale;
import com.lankaautocare.api.entity.RetailTransaction;
import com.lankaautocare.api.repository.FuelSaleRepository;
import com.lankaautocare.api.repository.RetailTransactionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    @Autowired
    private FuelSaleRepository fuelSaleRepository;

    @Autowired
    private RetailTransactionRepository retailTransactionRepository;

    // Real, measured revenue-by-hour for today — built from fuel pump sales
    // and retail POS transactions, the only two revenue sources that carry a
    // reliable timestamp of when the money actually came in.
    //
    // Workshop revenue is intentionally NOT included here: ServiceBooking has
    // no "paidAt" timestamp, only a creation date (createdAt) and a scheduled
    // appointment date (preferredDate) — neither tells you when a job's
    // payment was actually collected, only when it was booked or due. Mixing
    // that in would misrepresent *when* the cash came in. To include workshop
    // revenue here properly, add a `paidAt` LocalDateTime column to
    // ServiceBooking and set it inside settlePayment() at the moment a job is
    // marked PAID — that's the same fix needed for the "Collect Payment"
    // button this app is currently missing (see the FinanceDashboard notes).
    @GetMapping("/intraday-cashflow")
    @PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN', 'EXECUTIVE_OWNER')")
    public ResponseEntity<List<Map<String, Object>>> getIntradayCashflow() {
        LocalDate today = LocalDate.now();
        LocalDateTime startOfDay = today.atStartOfDay();
        LocalDateTime endOfDay = today.plusDays(1).atStartOfDay();

        double[] hourlyTotals = new double[24];

        List<FuelSale> fuelSales = fuelSaleRepository.findBySaleDateBetween(startOfDay, endOfDay);
        for (FuelSale sale : fuelSales) {
            if (sale.getSaleDate() != null && sale.getTotalCost() != null && !sale.isVoided()) {
                hourlyTotals[sale.getSaleDate().getHour()] += sale.getTotalCost().doubleValue();
            }
        }

        List<RetailTransaction> transactions = retailTransactionRepository.findByTransactionDateBetween(startOfDay, endOfDay);
        for (RetailTransaction txn : transactions) {
            if (txn.getTransactionDate() != null && txn.getTotalRevenue() != null) {
                hourlyTotals[txn.getTransactionDate().getHour()] += txn.getTotalRevenue();
            }
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (int hour = 0; hour < 24; hour++) {
            result.add(Map.of("hour", hour, "amount", hourlyTotals[hour]));
        }
        return ResponseEntity.ok(result);
    }
}