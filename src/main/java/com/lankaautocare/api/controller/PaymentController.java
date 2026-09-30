package com.lankaautocare.api.controller;

import com.lankaautocare.api.entity.DebtLedger;
import com.lankaautocare.api.service.DebtLedgerService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/payments")
// These endpoints write supplier debt records directly. They had no access
// check at all, so any logged-in user (customers included) could create,
// pay off or delete debts. Finance only.
@org.springframework.security.access.prepost.PreAuthorize("hasAnyAuthority('ACCOUNTS_FINANCE_OFFICER', 'SUPER_ADMIN')")
@CrossOrigin(origins = "*") // Allows your frontend/Postman to connect without CORS blocks
public class PaymentController {

    @Autowired
    private DebtLedgerService debtLedgerService;

    // 1. CREATE: Log a new supplier debt record
    @PostMapping("/debt")
    public ResponseEntity<DebtLedger> logPendingDebt(@RequestBody DebtLedger debtLedger) {
        DebtLedger savedDebt = debtLedgerService.logPendingDebt(debtLedger);
        return ResponseEntity.ok(savedDebt);
    }

    // 2. READ: Fetch all supplier debt ledgers and outstanding balances
    @GetMapping("/debts")
    public ResponseEntity<List<DebtLedger>> getAllDebts() {
        List<DebtLedger> debts = debtLedgerService.getAllDebts();
        return ResponseEntity.ok(debts);
    }

    // 3. UPDATE: Process a partial installment payment
    @PutMapping("/debt/{id}/pay")
    public ResponseEntity<DebtLedger> processInstallmentPayment(
            @PathVariable Long id,
            @RequestParam BigDecimal amount) {
        DebtLedger updatedDebt = debtLedgerService.processInstallmentPayment(id, amount);
        return ResponseEntity.ok(updatedDebt);
    }

    // 4. DELETE: Archive or remove voided debt records
    @DeleteMapping("/debt/{id}")
    public ResponseEntity<String> deleteDebt(@PathVariable Long id) {
        debtLedgerService.deleteDebt(id);
        return ResponseEntity.ok("Debt record deleted successfully.");
    }
}