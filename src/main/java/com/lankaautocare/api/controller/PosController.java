package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.PosCheckoutRequest;
import com.lankaautocare.api.entity.PricingRule;
import com.lankaautocare.api.entity.RetailTransaction;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.StockMovement;
import com.lankaautocare.api.repository.PricingRuleRepository;
import com.lankaautocare.api.repository.RetailTransactionRepository;
import com.lankaautocare.api.service.AuditLogService;
import com.lankaautocare.api.service.InvoiceService;
import com.lankaautocare.api.service.SparePartService;
import org.springframework.web.server.ResponseStatusException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/pos")
public class PosController {

    @Autowired
    private SparePartService sparePartService;

    @Autowired
    private RetailTransactionRepository retailTransactionRepository;

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private InvoiceService invoiceService;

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

        // 1. Calculate Raw Parts Cost (Subtotal). Stock is taken after the sale is
        // saved (below) so each stock movement can reference the POS transaction;
        // @Transactional rolls everything back if any item is short.
        for (PosCheckoutRequest.CartItem item : request.getCartItems()) {
            if (item.getPartId() == null) return ResponseEntity.badRequest().body("Each cart line needs a part.");
            if (item.getQuantity() <= 0) return ResponseEntity.badRequest().body("Quantities must be greater than zero.");
            SparePart usedPart;
            try {
                usedPart = sparePartService.getPart(item.getPartId());
            } catch (IllegalArgumentException e) {
                return ResponseEntity.badRequest().body(e.getMessage());
            }
            // Discontinued parts stay in the catalogue for history only.
            if (!usedPart.getActive()) {
                return ResponseEntity.badRequest().body(usedPart.getName() + " is discontinued and can't be sold.");
            }
            if (usedPart.getCurrentStock() < item.getQuantity()) {
                return ResponseEntity.badRequest().body("Insufficient stock for " + usedPart.getName() + " (only " + usedPart.getCurrentStock() + " left).");
            }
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

        try {
            for (PosCheckoutRequest.CartItem item : request.getCartItems()) {
                sparePartService.deductStock(item.getPartId(), item.getQuantity(), StockMovement.POS_SALE, "POS-" + savedTransaction.getTransactionId());
            }
        } catch (IllegalArgumentException e) {
            // e.g. the same part twice in the cart exceeding stock — undo the whole sale.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return ResponseEntity.badRequest().body(e.getMessage());
        }

        // 5. Invoice + payment with a receipt number (cash tendered/change, card, transfer).
        Map<String, Object> billing;
        try {
            billing = invoiceService.recordPosSale(savedTransaction, request.getPaymentMethod(), request.getAmountTendered(), request.getPaymentReference());
        } catch (ResponseStatusException e) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return ResponseEntity.status(e.getStatusCode()).body(e.getReason());
        }

        // AUDIT EVENT
        auditLogService.logAction("POS_CHECKOUT", "Processed retail checkout for Net Rs. " + finalNetTotal + ". Customer: " + transaction.getCustomerName());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("transaction", savedTransaction);
        out.putAll(billing);
        return ResponseEntity.ok(out);
    }
}