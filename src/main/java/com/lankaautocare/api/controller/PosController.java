package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.PosCheckoutRequest;
import com.lankaautocare.api.entity.PricingRule;
import com.lankaautocare.api.entity.RetailTransaction;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.repository.PricingRuleRepository;
import com.lankaautocare.api.repository.RetailTransactionRepository;
import com.lankaautocare.api.service.AuditLogService;
import com.lankaautocare.api.service.SparePartService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/pos")
@CrossOrigin(origins = "http://localhost:3000")
public class PosController {

    @Autowired
    private SparePartService sparePartService;

    @Autowired
    private RetailTransactionRepository retailTransactionRepository;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private PricingRuleRepository pricingRuleRepository; // NEW: Injected Pricing Engine

    @GetMapping("/history")
    public ResponseEntity<List<RetailTransaction>> getHistory() {
        return ResponseEntity.ok(retailTransactionRepository.findAll());
    }

    @PostMapping("/checkout")
    @Transactional
    public ResponseEntity<?> processCheckout(@RequestBody PosCheckoutRequest request) {
        double subTotal = 0.0;
        StringBuilder receiptBuilder = new StringBuilder();

        if (request.getCartItems() == null || request.getCartItems().isEmpty()) {
            return ResponseEntity.badRequest().body("Cart is empty.");
        }

        // 1. Calculate Raw Parts Cost (Subtotal)
        for (PosCheckoutRequest.CartItem item : request.getCartItems()) {
            SparePart usedPart = sparePartService.deductStock(item.getPartId(), item.getQuantity());
            double lineTotal = usedPart.getUnitPrice().doubleValue() * item.getQuantity();
            subTotal += lineTotal;

            receiptBuilder.append(item.getQuantity())
                    .append("x ")
                    .append(usedPart.getName())
                    .append(" (@ Rs.").append(usedPart.getUnitPrice()).append(")\n");
        }

        // 2. APPLY DYNAMIC PRICING RULES
        List<PricingRule> activeRules = pricingRuleRepository.findByIsActiveTrue();
        double totalDiscountPercent = 0.0;
        double totalTaxPercent = 0.0;

        for (PricingRule rule : activeRules) {
            if ("DISCOUNT".equalsIgnoreCase(rule.getRuleType())) {
                totalDiscountPercent += rule.getPercentage();
            } else if ("TAX".equalsIgnoreCase(rule.getRuleType())) {
                totalTaxPercent += rule.getPercentage();
            }
        }

        double discountAmount = subTotal * (totalDiscountPercent / 100.0);
        double taxableAmount = subTotal - discountAmount;
        double taxAmount = taxableAmount * (totalTaxPercent / 100.0);
        double finalNetTotal = taxableAmount + taxAmount;

        // 3. Generate Itemized Receipt
        receiptBuilder.append("\n--- FINANCIAL BREAKDOWN ---\n");
        receiptBuilder.append("Subtotal: Rs.").append(String.format("%.2f", subTotal)).append("\n");
        if (totalDiscountPercent > 0) {
            receiptBuilder.append("Discount (").append(totalDiscountPercent).append("%): -Rs.").append(String.format("%.2f", discountAmount)).append("\n");
        }
        if (totalTaxPercent > 0) {
            receiptBuilder.append("Tax (").append(totalTaxPercent).append("%): +Rs.").append(String.format("%.2f", taxAmount)).append("\n");
        }
        receiptBuilder.append("Net Paid: Rs.").append(String.format("%.2f", finalNetTotal)).append("\n");

        // 4. WRITE STRICT ACCOUNTING COLUMNS
        RetailTransaction transaction = new RetailTransaction();
        transaction.setCustomerName(request.getCustomerName() != null && !request.getCustomerName().isEmpty() ? request.getCustomerName() : "Walk-in Customer");
        transaction.setItemsSummary(receiptBuilder.toString());

        transaction.setSubTotal(subTotal);
        transaction.setDiscountAmount(discountAmount);
        transaction.setTaxAmount(taxAmount);
        transaction.setNetTotal(finalNetTotal);
        transaction.setTotalRevenue(finalNetTotal); // Keep for backend/frontend compatibility

        RetailTransaction savedTransaction = retailTransactionRepository.save(transaction);

        // AUDIT EVENT
        auditLogService.logAction("POS_CHECKOUT", "Processed retail checkout for Net Rs. " + finalNetTotal + ". Customer: " + transaction.getCustomerName());

        return ResponseEntity.ok(savedTransaction);
    }
}