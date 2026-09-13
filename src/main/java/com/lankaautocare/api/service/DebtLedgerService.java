package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.DebtLedger;
import com.lankaautocare.api.repository.DebtLedgerRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Service
public class DebtLedgerService {

    @Autowired
    private DebtLedgerRepository debtLedgerRepository;

    // Create / Log new supplier debt
    public DebtLedger logPendingDebt(DebtLedger debtLedger) {
        return debtLedgerRepository.save(debtLedger);
    }

    // Read / Fetch all supplier debt ledgers
    public List<DebtLedger> getAllDebts() {
        return debtLedgerRepository.findAll();
    }

    // Read / Fetch debt by ID
    public Optional<DebtLedger> getDebtById(Long id) {
        return debtLedgerRepository.findById(id);
    }

    // Update / Process partial installment payment
    public DebtLedger processInstallmentPayment(Long debtID, BigDecimal paymentAmount) {
        DebtLedger debt = debtLedgerRepository.findById(debtID)
                .orElseThrow(() -> new RuntimeException("Debt record not found with ID: " + debtID));

        // Subtract payment from current balance
        BigDecimal newBalance = debt.getBalance().subtract(paymentAmount);

        if (newBalance.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Payment amount exceeds the remaining debt balance!");
        }

        debt.setBalance(newBalance);
        return debtLedgerRepository.save(debt);
    }

    // Delete / Archive debt record
    public void deleteDebt(Long id) {
        debtLedgerRepository.deleteById(id);
    }
}