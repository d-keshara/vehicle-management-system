package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

// Parts Inventory (proposal Function 3). Every change to a part's stock goes
// through here and is written to the stock_movement ledger; low stock raises
// notifications to the inventory managers.
@Service
public class SparePartService {

    private static final List<String> OPEN_ORDER_STATUSES = List.of("PENDING_DISPATCH", "DISPATCHED");

    @Autowired private SparePartRepository sparePartRepository;
    @Autowired private StockMovementRepository movementRepository;
    @Autowired private SupplyRequestRepository supplyRequestRepository;
    @Autowired private AccountsPayableRepository accountsPayableRepository;
    @Autowired private DebtLedgerRepository debtLedgerRepository;
    @Autowired private UserAccountRepository userAccountRepository;
    @Autowired private EmailService emailService;
    @Autowired private AuditLogService auditLogService;

    // --- Catalogue ------------------------------------------------------------------

    public List<SparePart> getAllParts() {
        return sparePartRepository.findAll();
    }

    public SparePart getPart(Long id) {
        return sparePartRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("Part not found with ID: " + id));
    }

    public Optional<SparePart> findByCode(String partCode) {
        return partCode == null ? Optional.empty() : sparePartRepository.findFirstByPartCodeIgnoreCase(partCode.trim());
    }

    // Standard inventory addition (Restored to fix controller compilation)
    @Transactional
    public SparePart addPart(SparePart part) {
        return addPart(part, "Opening stock");
    }

    @Transactional
    public SparePart addPart(SparePart part, String openingReason) {
        validate(part);
        // Two parts sharing a code would let a purchase order credit stock to the wrong one.
        if (findByCode(part.getPartCode()).isPresent()) {
            throw new IllegalArgumentException("A part with code " + part.getPartCode() + " already exists.");
        }
        part.setPartID(null);
        part.setActive(true);
        SparePart saved = sparePartRepository.save(part);
        if (saved.getCurrentStock() > 0) {
            record(saved, StockMovement.INITIAL, saved.getCurrentStock(), null, openingReason);
        }
        auditLogService.logAction("PART_CREATED", saved.getPartCode() + " " + saved.getName() + " registered with " + saved.getCurrentStock() + " units");
        return saved;
    }

    // --- ENTERPRISE FIX: Unified Inventory & Debt Synchronization ---
    @Transactional
    public SparePart processSupplierDelivery(SparePart part, Supplier supplier, Double totalBatchCost, LocalDate invoiceDueDate) {
        String supplierName = supplier.getCompanyName();
        // 1. Log the physical inventory to the shelf (duplicate-code guard + opening movement).
        SparePart savedPart = addPart(part, "Initial purchase from " + supplierName);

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

    // Details only — stock is changed through adjustStock() so every change has a reason.
    @Transactional
    public SparePart updatePart(Long id, SparePart changes) {
        SparePart part = getPart(id);
        if (changes.getCurrentStock() != null && !changes.getCurrentStock().equals(part.getCurrentStock())) {
            throw new IllegalArgumentException("Stock can't be edited here — use \"Adjust stock\" so the change is recorded with a reason.");
        }
        changes.setCurrentStock(part.getCurrentStock());
        validate(changes);
        Optional<SparePart> clash = findByCode(changes.getPartCode());
        if (clash.isPresent() && !clash.get().getPartID().equals(id)) {
            throw new IllegalArgumentException("Part code " + changes.getPartCode() + " is already used by another part.");
        }

        part.setPartCode(changes.getPartCode());
        part.setName(changes.getName());
        part.setDescription(changes.getDescription());
        part.setCategory(changes.getCategory());
        part.setUnitPrice(changes.getUnitPrice());
        part.setMinimumStockLevel(changes.getMinimumStockLevel());
        part.setReorderQuantity(changes.getReorderQuantity() != null && changes.getReorderQuantity() > 0 ? changes.getReorderQuantity() : null);
        return sparePartRepository.save(part);
    }

    // Parts with movement history are discontinued instead (see setActive).
    @Transactional
    public void deletePart(Long id) {
        SparePart part = getPart(id);
        if (movementRepository.existsByPartIdAndTypeNot(id, StockMovement.INITIAL)) {
            throw new IllegalArgumentException(part.getName() + " has stock history (jobs, sales or orders) — discontinue it instead of deleting.");
        }
        movementRepository.deleteAll(movementRepository.findByPartIdOrderByCreatedAtDesc(id));
        sparePartRepository.delete(part);
        auditLogService.logAction("PART_DELETED", part.getPartCode() + " " + part.getName());
    }

    @Transactional
    public SparePart setActive(Long id, boolean active) {
        SparePart part = getPart(id);
        part.setActive(active);
        SparePart saved = sparePartRepository.save(part);
        auditLogService.logAction(active ? "PART_REACTIVATED" : "PART_DISCONTINUED", part.getPartCode() + " " + part.getName());
        return saved;
    }

    // --- Stock movements ---------------------------------------------------------------

    // Physical stock count: sets stock to what was counted and records the difference.
    @Transactional
    public SparePart adjustStock(Long id, Integer countedQuantity, String reason) {
        SparePart part = getPart(id);
        if (countedQuantity == null || countedQuantity < 0) throw new IllegalArgumentException("Enter the counted quantity (0 or more).");
        String why = reason == null ? "" : reason.trim();
        if (why.length() < 5) throw new IllegalArgumentException("Please give a reason for the adjustment (e.g. \"Monthly stock count\").");
        if (why.length() > 300) throw new IllegalArgumentException("Reason is too long (300 characters max).");
        int delta = countedQuantity - part.getCurrentStock();
        if (delta == 0) throw new IllegalArgumentException("The counted quantity matches the system stock — nothing to adjust.");

        int before = part.getCurrentStock();
        part.setCurrentStock(countedQuantity);
        SparePart saved = sparePartRepository.save(part);
        record(saved, StockMovement.ADJUSTMENT, delta, null, why);
        auditLogService.logAction("STOCK_ADJUSTED", String.format("%s %s: %d -> %d (%+d) — %s", part.getPartCode(), part.getName(), before, countedQuantity, delta, why));
        alertIfCrossedMinimum(saved, before);
        return saved;
    }

    // Take stock out for a job (JOB_USAGE), a sale (POS_SALE) or a return (RMA_OUT).
    @Transactional
    public SparePart deductStock(Long partId, int quantity, String type, String reference) {
        SparePart part = getPart(partId);
        if (quantity <= 0) throw new IllegalArgumentException("Quantity must be greater than zero.");
        if (part.getCurrentStock() < quantity) {
            throw new IllegalArgumentException("Insufficient stock for part: " + part.getName() + " (only " + part.getCurrentStock() + " left).");
        }
        int before = part.getCurrentStock();
        part.setCurrentStock(before - quantity);
        SparePart saved = sparePartRepository.save(part);
        record(saved, type, -quantity, reference, null);
        alertIfCrossedMinimum(saved, before);
        return saved;
    }

    // Purchase order received: stock in at the supplier-confirmed cost; optional new retail price.
    @Transactional
    public Optional<SparePart> receivePurchase(String partCode, int quantity, Double unitCost, Double newRetailPrice, String reference) {
        Optional<SparePart> found = findByCode(partCode);
        found.ifPresent(part -> {
            if (unitCost != null && unitCost > 0) part.setCostPrice(BigDecimal.valueOf(unitCost));
            if (newRetailPrice != null && newRetailPrice > 0) part.setUnitPrice(BigDecimal.valueOf(newRetailPrice));
            addStock(part, quantity, StockMovement.PURCHASE, reference, null);
        });
        return found;
    }

    @Transactional
    public Optional<SparePart> receiveReplacement(String partCode, int quantity, String reference) {
        Optional<SparePart> found = findByCode(partCode);
        found.ifPresent(part -> addStock(part, quantity, StockMovement.RMA_REPLACEMENT, reference, "Replacement for defective stock"));
        return found;
    }

    public List<StockMovement> movementsFor(Long partId) {
        return movementRepository.findByPartIdOrderByCreatedAtDesc(partId);
    }

    public List<StockMovement> recentMovements() {
        return movementRepository.findTop100ByOrderByCreatedAtDesc();
    }

    // --- Low stock & reporting ------------------------------------------------------------

    // Active parts at or below their minimum, with quantity already on order so
    // nobody orders the same stock twice.
    public List<Map<String, Object>> lowStock() {
        Map<String, Integer> onOrder = supplyRequestRepository.findByStatusIn(OPEN_ORDER_STATUSES).stream()
                .filter(o -> o.getPartCode() != null)
                .collect(Collectors.groupingBy(o -> o.getPartCode().toUpperCase(), Collectors.summingInt(o -> o.getQuantityRequested() == null ? 0 : o.getQuantityRequested())));

        return sparePartRepository.findAll().stream()
                .filter(p -> p.getActive() && p.isLowStock())
                .sorted(Comparator.comparingInt((SparePart p) -> p.getCurrentStock()).thenComparing(SparePart::getName))
                .map(p -> {
                    int ordered = onOrder.getOrDefault(p.getPartCode().toUpperCase(), 0);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("part", p);
                    row.put("onOrder", ordered);
                    row.put("suggestedOrder", Math.max(0, p.getSuggestedReorderQuantity() - ordered));
                    row.put("outOfStock", p.getCurrentStock() == 0);
                    return row;
                }).toList();
    }

    public Map<String, Object> summary() {
        List<SparePart> parts = sparePartRepository.findAll();
        List<SparePart> active = parts.stream().filter(SparePart::getActive).toList();
        BigDecimal costValue = BigDecimal.ZERO, retailValue = BigDecimal.ZERO;
        int missingCost = 0;
        for (SparePart p : active) {
            BigDecimal qty = BigDecimal.valueOf(p.getCurrentStock());
            retailValue = retailValue.add(p.getUnitPrice().multiply(qty));
            if (p.getCostPrice() != null) costValue = costValue.add(p.getCostPrice().multiply(qty));
            else if (p.getCurrentStock() > 0) missingCost++;
        }

        List<StockMovement> last30 = movementRepository.findByCreatedAtAfter(LocalDateTime.now().minusDays(30));
        Map<String, Integer> byType = last30.stream().collect(Collectors.groupingBy(StockMovement::getType, TreeMap::new, Collectors.summingInt(m -> Math.abs(m.getQuantityChange()))));
        List<Map<String, Object>> topUsed = last30.stream()
                .filter(m -> StockMovement.JOB_USAGE.equals(m.getType()) || StockMovement.POS_SALE.equals(m.getType()))
                .collect(Collectors.groupingBy(StockMovement::getPartId))
                .values().stream()
                .map(list -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("partId", list.get(0).getPartId());
                    row.put("partCode", list.get(0).getPartCode());
                    row.put("partName", list.get(0).getPartName());
                    row.put("quantity", list.stream().mapToInt(m -> -m.getQuantityChange()).sum());
                    return row;
                })
                .sorted((a, b) -> (Integer) b.get("quantity") - (Integer) a.get("quantity"))
                .limit(5).toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("activeParts", active.size());
        out.put("discontinuedParts", parts.size() - active.size());
        out.put("totalUnits", active.stream().mapToInt(SparePart::getCurrentStock).sum());
        out.put("lowStock", active.stream().filter(p -> p.isLowStock() && p.getCurrentStock() > 0).count());
        out.put("outOfStock", active.stream().filter(p -> p.getCurrentStock() == 0).count());
        out.put("stockValueAtCost", costValue.setScale(2, RoundingMode.HALF_UP));
        out.put("stockValueAtRetail", retailValue.setScale(2, RoundingMode.HALF_UP));
        out.put("partsMissingCost", missingCost);
        out.put("movementsLast30Days", byType);
        out.put("topUsedLast30Days", topUsed);
        return out;
    }

    // Weekdays 08:00: one digest email to the inventory managers if anything is low.
    @Scheduled(cron = "0 0 8 * * MON-SAT")
    public void dailyLowStockDigest() {
        List<Map<String, Object>> low = lowStock();
        if (low.isEmpty()) return;
        StringBuilder body = new StringBuilder("These parts are at or below their minimum stock level:\n\n");
        for (Map<String, Object> row : low) {
            SparePart p = (SparePart) row.get("part");
            body.append(String.format("- %s %s: %d in stock (minimum %d)%s%s%n", p.getPartCode(), p.getName(), p.getCurrentStock(), p.getMinimumStockLevel(),
                    (Integer) row.get("onOrder") > 0 ? ", " + row.get("onOrder") + " on order" : "",
                    (Integer) row.get("suggestedOrder") > 0 ? ", suggest ordering " + row.get("suggestedOrder") : ""));
        }
        body.append("\nOpen the Parts Inventory page to raise purchase orders.\n\nLanka Auto Care");
        notifyInventoryManagers(low.size() + " spare part(s) are low on stock", body.toString());
    }

    // --- helpers ------------------------------------------------------------------------------

    private void addStock(SparePart part, int quantity, String type, String reference, String reason) {
        if (quantity <= 0) throw new IllegalArgumentException("Quantity must be greater than zero.");
        part.setCurrentStock(part.getCurrentStock() + quantity);
        SparePart saved = sparePartRepository.save(part);
        record(saved, type, quantity, reference, reason);
    }

    private void record(SparePart part, String type, int change, String reference, String reason) {
        StockMovement m = new StockMovement();
        m.setPartId(part.getPartID());
        m.setPartCode(part.getPartCode());
        m.setPartName(part.getName());
        m.setType(type);
        m.setQuantityChange(change);
        m.setStockAfter(part.getCurrentStock());
        m.setReference(reference);
        m.setReason(reason);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        m.setPerformedBy(auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName()) ? auth.getName() : "SYSTEM_AUTO");
        movementRepository.save(m);
    }

    // Immediate alert the moment a part drops to (or below) its minimum.
    private void alertIfCrossedMinimum(SparePart part, int stockBefore) {
        int min = part.getMinimumStockLevel();
        if (stockBefore > min && part.getCurrentStock() <= min && part.getActive()) {
            String state = part.getCurrentStock() == 0 ? "is OUT OF STOCK" : "is low on stock";
            auditLogService.logAction("LOW_STOCK", part.getPartCode() + " " + part.getName() + " " + state + " (" + part.getCurrentStock() + " left, minimum " + min + ")");
            notifyInventoryManagers(part.getName() + " " + state,
                    part.getPartCode() + " " + part.getName() + " " + state + ".\n\n"
                            + "In stock: " + part.getCurrentStock() + "\nMinimum level: " + min
                            + "\nSuggested order: " + part.getSuggestedReorderQuantity() + " units\n\n"
                            + "Open the Parts Inventory page to raise a purchase order.\n\nLanka Auto Care");
        }
    }

    private void notifyInventoryManagers(String subject, String body) {
        userAccountRepository.findByRoleIgnoreCase("INVENTORY_MANAGER").stream()
                .filter(UserAccount::isAccountEnabled)
                .forEach(u -> emailService.sendPlainEmail(u.getEmail(), "[Inventory] " + subject, body));
    }

    private static void validate(SparePart p) {
        String code = p.getPartCode() == null ? "" : p.getPartCode().trim().toUpperCase();
        if (code.length() < 2 || code.length() > 30) throw new IllegalArgumentException("Part code must be 2–30 characters.");
        p.setPartCode(code);
        if (p.getName() == null || p.getName().trim().length() < 2) throw new IllegalArgumentException("Part name is required.");
        p.setName(p.getName().trim());
        if (p.getCategory() == null || p.getCategory().isBlank()) throw new IllegalArgumentException("Category is required.");
        if (p.getUnitPrice() == null || p.getUnitPrice().signum() < 0) throw new IllegalArgumentException("Price can't be negative.");
        if (p.getCurrentStock() == null || p.getCurrentStock() < 0) throw new IllegalArgumentException("Stock can't be negative.");
        if (p.getMinimumStockLevel() == null || p.getMinimumStockLevel() < 0) throw new IllegalArgumentException("Minimum stock level can't be negative.");
        if (p.getReorderQuantity() != null && p.getReorderQuantity() < 0) throw new IllegalArgumentException("Reorder quantity can't be negative.");
    }
}
