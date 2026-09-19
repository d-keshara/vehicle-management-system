package com.lankaautocare.api.controller;

import com.lankaautocare.api.dto.PosCheckoutRequest;
import com.lankaautocare.api.entity.RetailTransaction;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.repository.RetailTransactionRepository;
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

    // NEW: Fetch transaction history for the right-hand UI pane
    @GetMapping("/history")
    public ResponseEntity<List<RetailTransaction>> getHistory() {
        return ResponseEntity.ok(retailTransactionRepository.findAll());
    }

    @PostMapping("/checkout")
    @Transactional
    public ResponseEntity<?> processCheckout(@RequestBody PosCheckoutRequest request) {
        double grandTotal = 0.0;
        StringBuilder receiptBuilder = new StringBuilder();

        if (request.getCartItems() == null || request.getCartItems().isEmpty()) {
            return ResponseEntity.badRequest().body("Cart is empty.");
        }

        for (PosCheckoutRequest.CartItem item : request.getCartItems()) {
            // Log exactly what is coming in to help debug if it fails again
            System.out.println("Processing Part ID: " + item.getPartId() + " | QTY: " + item.getQuantity());

            SparePart usedPart = sparePartService.deductStock(item.getPartId(), item.getQuantity());

            double lineTotal = usedPart.getUnitPrice().doubleValue() * item.getQuantity();
            grandTotal += lineTotal;

            receiptBuilder.append(item.getQuantity())
                    .append("x ")
                    .append(usedPart.getName())
                    .append(" (@ Rs.").append(usedPart.getUnitPrice()).append(")\n");
        }

        RetailTransaction transaction = new RetailTransaction();
        transaction.setCustomerName(request.getCustomerName() != null && !request.getCustomerName().isEmpty() ? request.getCustomerName() : "Walk-in Customer");
        transaction.setItemsSummary(receiptBuilder.toString());
        transaction.setTotalRevenue(grandTotal);

        RetailTransaction savedTransaction = retailTransactionRepository.save(transaction);
        return ResponseEntity.ok(savedTransaction);
    }
}