package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.AccountsPayable;
import com.lankaautocare.api.entity.DebtLedger;
import com.lankaautocare.api.entity.SparePart;
import com.lankaautocare.api.entity.Supplier;
import com.lankaautocare.api.repository.AccountsPayableRepository;
import com.lankaautocare.api.repository.DebtLedgerRepository;
import com.lankaautocare.api.repository.SparePartRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class SparePartService {

    @Autowired
    private SparePartRepository sparePartRepository;

    @Autowired
    private AccountsPayableRepository accountsPayableRepository;

    @Autowired
    private DebtLedgerRepository debtLedgerRepository;

    public List<SparePart> getAllParts() {
        return sparePartRepository.findAll();
    }

    // Standard inventory addition (Restored to fix controller compilation)
    public SparePart addPart(SparePart part) {
        // NEW: without this, two parts could silently share a partCode.
        // SupplyRequestController.receiveOrder() matches the part to restock
        // by partCode.equalsIgnoreCase(...).findFirst() — if two rows share a
        // code, a purchase order could credit stock to the wrong one with no
        // error at all.
        if (sparePartRepository.findAll().stream().anyMatch(p -> p.getPartCode().equalsIgnoreCase(part.getPartCode()))) {
            throw new RuntimeException("A part with code " + part.getPartCode() + " already exists.");
        }
        return sparePartRepository.save(part);
    }

    // --- ENTERPRISE FIX: Unified Inventory & Debt Synchronization ---
    @Transactional
    public SparePart processSupplierDelivery(SparePart part, Supplier supplier, Double totalBatchCost, LocalDate invoiceDueDate) {
        String supplierName = supplier.getCompanyName();
        // 1. Log the physical inventory to the shelf — routed through addPart()
        // rather than saving directly, so the duplicate-part-code guard
        // applies here too, not just on the plain "Register to Inventory" path.
        SparePart savedPart = addPart(part);

        // 2. Automatically generate the Finance Invoice
        AccountsPayable invoice = new AccountsPayable();
        invoice.setSupplierName(supplierName);
        invoice.setSupplierId(supplier.getId());
        invoice.setSupplyCategory("SPARE_PARTS");
        invoice.setTotalInvoiceAmount(totalBatchCost);
        invoice.setAmountPaid(0.0);
        invoice.setStatus("UNPAID");
        invoice.setDueDate(invoiceDueDate);
        accountsPayableRepository.save(invoice);

        // 3. Automatically sync the Master Debt Ledger
        DebtLedger supplierLedger = debtLedgerRepository.findBySupplierID(supplierName)
                .orElse(new DebtLedger());

        if (supplierLedger.getDebtID() == null) {
            supplierLedger.setSupplierID(supplierName);
            supplierLedger.setTotalAmount(BigDecimal.ZERO);
            supplierLedger.setBalance(BigDecimal.ZERO);
            supplierLedger.setDueDate(LocalDateTime.now().plusDays(30));
        }

        BigDecimal invoiceAmt = BigDecimal.valueOf(totalBatchCost);
        supplierLedger.setTotalAmount(supplierLedger.getTotalAmount().add(invoiceAmt));
        supplierLedger.setBalance(supplierLedger.getBalance().add(invoiceAmt));
        debtLedgerRepository.save(supplierLedger);

        return savedPart;
    }

    public SparePart updatePart(Long id, SparePart updatedPart) {
        return sparePartRepository.findById(id).map(part -> {
            // NEW: same duplicate-code protection as addPart(), but allowing
            // a part to keep its own existing code unchanged.
            boolean codeTakenByAnotherPart = sparePartRepository.findAll().stream()
                    .anyMatch(p -> !p.getPartID().equals(id) && p.getPartCode().equalsIgnoreCase(updatedPart.getPartCode()));
            if (codeTakenByAnotherPart) {
                throw new RuntimeException("Part code " + updatedPart.getPartCode() + " is already used by another part.");
            }

            part.setPartCode(updatedPart.getPartCode());
            part.setName(updatedPart.getName());
            part.setCategory(updatedPart.getCategory());
            part.setUnitPrice(updatedPart.getUnitPrice());
            part.setCurrentStock(updatedPart.getCurrentStock());
            part.setMinimumStockLevel(updatedPart.getMinimumStockLevel());
            return sparePartRepository.save(part);
        }).orElseThrow(() -> new RuntimeException("Part not found with ID: " + id));
    }

    public void deletePart(Long id) {
        if (!sparePartRepository.existsById(id)) {
            throw new RuntimeException("Part not found with ID: " + id);
        }
        sparePartRepository.deleteById(id);
    }

    public SparePart deductStock(Long partId, int quantityUsed) {
        SparePart part = sparePartRepository.findById(partId)
                .orElseThrow(() -> new RuntimeException("Part not found with ID: " + partId));

        if (part.getCurrentStock() < quantityUsed) {
            throw new RuntimeException("Insufficient stock for part: " + part.getName());
        }

        part.setCurrentStock(part.getCurrentStock() - quantityUsed);
        return sparePartRepository.save(part);
    }
}