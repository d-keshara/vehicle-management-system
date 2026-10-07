package com.lankaautocare.api.service;

import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.CustomerInvoiceRepository;
import com.lankaautocare.api.repository.WarrantyClaimRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Warranty & RMA (proposal Function 5): verify a part's warranty against the
// invoice it was sold on, then settle the customer's claim with a replacement
// or a refund and raise the supplier return for the defective unit.
@Service
public class WarrantyService {

    // An invoice item line, e.g. "2x Brake Pad Set (@ Rs.4500.00)".
    private static final Pattern ITEM_LINE = Pattern.compile("^(\\d+)x (.+) \\(@ Rs\\.([0-9.]+)\\)$");
    private static final List<String> REFUND_METHODS = List.of("CASH", "CARD", "BANK_TRANSFER");

    @Autowired private CustomerInvoiceRepository invoiceRepository;
    @Autowired private WarrantyClaimRepository claimRepository;
    @Autowired private RmaService rmaService;
    @Autowired private SparePartService sparePartService;
    @Autowired private SupplierService supplierService;
    @Autowired private ExpenseService expenseService;
    @Autowired private AuditLogService auditLogService;

    // Warranty for parts that don't set their own period.
    @Value("${autocare.warranty.default-months:6}")
    private int defaultMonths;

    public record ClaimRequest(String invoiceNumber, String partCode, Integer quantity, String defect, String resolution,
                               Long supplierId, Double refundAmount, String refundMethod, String refundReference) {}

    // What the invoice says about one part, and whether a claim can be made today.
    private record Check(CustomerInvoice invoice, SparePart part, boolean onInvoice, int purchased, BigDecimal unitPricePaid,
                         int months, LocalDate purchaseDate, LocalDate expiresOn, int claimed, String problem) {
        int claimable() {
            return Math.max(0, purchased - claimed);
        }
        boolean valid() {
            return problem == null;
        }
    }

    // Verify the digital warranty: is this part on that bill, and still covered?
    public Map<String, Object> check(String invoiceNumber, String partCode) {
        Check c = verify(invoiceNumber, partCode);
        LocalDate today = LocalDate.now();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("valid", c.valid());
        out.put("reason", c.valid() ? "Covered — " + c.claimable() + " unit(s) can be claimed." : c.problem());
        out.put("invoiceId", c.invoice().getInvoiceId());
        out.put("invoiceNumber", c.invoice().getInvoiceNumber());
        out.put("invoiceStatus", c.invoice().getStatus());
        out.put("customerName", c.invoice().getCustomerName());
        out.put("vehicleRegNo", c.invoice().getVehicleRegNo());
        out.put("partCode", c.part().getPartCode());
        out.put("partName", c.part().getName());
        out.put("onInvoice", c.onInvoice());
        out.put("quantityPurchased", c.purchased());
        out.put("unitPricePaid", c.unitPricePaid());
        out.put("warrantyMonths", c.months());
        out.put("purchaseDate", c.purchaseDate().toString());
        out.put("expiresOn", c.expiresOn().toString());
        out.put("daysLeft", ChronoUnit.DAYS.between(today, c.expiresOn()));
        out.put("quantityClaimed", c.claimed());
        out.put("quantityClaimable", c.valid() ? c.claimable() : 0);
        out.put("stockAvailable", c.part().getCurrentStock());
        out.put("claims", claimRepository.findByInvoiceIdAndPartCode(c.invoice().getInvoiceId(), c.part().getPartCode()));
        return out;
    }

    @Transactional
    public WarrantyClaim claim(ClaimRequest req) {
        // Lock the bill first, so a second claim on it waits and then sees this one's units.
        invoiceRepository.findByInvoiceNumberForUpdate(req.invoiceNumber() == null ? "" : req.invoiceNumber().trim().toUpperCase());
        Check c = verify(req.invoiceNumber(), req.partCode());
        if (!c.valid()) throw bad(c.problem());

        int qty = req.quantity() == null ? 0 : req.quantity();
        if (qty < 1) throw bad("Enter how many units are being claimed.");
        if (qty > c.claimable()) throw bad("Only " + c.claimable() + " unit(s) on " + c.invoice().getInvoiceNumber() + " can still be claimed.");
        String defect = req.defect() == null ? "" : req.defect().trim();
        if (defect.length() < 10 || defect.length() > 500) throw bad("Describe the defect in 10 to 500 characters.");
        String resolution = req.resolution() == null ? "" : req.resolution().trim().toUpperCase();
        if (!WarrantyClaim.REPLACEMENT.equals(resolution) && !WarrantyClaim.REFUND.equals(resolution)) throw bad("Resolution must be REPLACEMENT or REFUND.");

        Supplier supplier;
        try {
            supplier = supplierService.require(req.supplierId());
        } catch (RuntimeException e) {
            throw bad("Choose the supplier the defective part goes back to.");
        }
        if (!supplier.supplies(Supplier.SPARE_PARTS)) throw bad(supplier.getCompanyName() + " isn't a spare-parts supplier.");

        WarrantyClaim claim = new WarrantyClaim();
        claim.setInvoiceId(c.invoice().getInvoiceId());
        claim.setInvoiceNumber(c.invoice().getInvoiceNumber());
        claim.setCustomerName(c.invoice().getCustomerName());
        claim.setPartCode(c.part().getPartCode());
        claim.setPartName(c.part().getName());
        claim.setQuantity(qty);
        claim.setPurchaseDate(c.purchaseDate());
        claim.setWarrantyMonths(c.months());
        claim.setExpiresOn(c.expiresOn());
        claim.setDefect(defect);
        claim.setResolution(resolution);
        claim.setSupplierId(supplier.getId());
        claim.setSupplierName(supplier.getCompanyName());
        claim.setHandledBy(currentUser());
        WarrantyClaim saved = claimRepository.save(claim);
        saved.setClaimNumber(String.format("WC-%d-%05d", LocalDate.now().getYear(), saved.getClaimId()));

        if (WarrantyClaim.REPLACEMENT.equals(resolution)) {
            // The customer leaves with a new unit from the shelf.
            try {
                sparePartService.deductStock(c.part().getPartID(), qty, StockMovement.WARRANTY_OUT, saved.getClaimNumber());
            } catch (IllegalArgumentException e) {
                throw bad("Not enough stock to replace it (" + c.part().getCurrentStock() + " left). Offer a refund instead.");
            }
        } else {
            // Money back, recorded as an expense so it shows in the books and the day close.
            BigDecimal ceiling = c.unitPricePaid().multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            BigDecimal refund = req.refundAmount() == null ? ceiling : BigDecimal.valueOf(req.refundAmount()).setScale(2, RoundingMode.HALF_UP);
            if (refund.signum() <= 0) throw bad("Enter the amount to refund.");
            if (refund.compareTo(ceiling) > 0) throw bad("The refund can't be more than what was paid for the part (Rs. " + ceiling + ").");
            String method = req.refundMethod() == null || req.refundMethod().isBlank() ? "CASH" : req.refundMethod().trim().toUpperCase();
            if (!REFUND_METHODS.contains(method)) throw bad("Refund method must be CASH, CARD or BANK_TRANSFER.");
            Expense expense = expenseService.create(new ExpenseService.ExpenseRequest(null, "CUSTOMER_REFUND",
                    "Warranty refund " + saved.getClaimNumber() + " — " + qty + "x " + c.part().getName() + " (" + c.invoice().getInvoiceNumber() + ")",
                    c.invoice().getCustomerName(), refund.doubleValue(), method, req.refundReference()));
            saved.setRefundAmount(refund);
            saved.setRefundExpenseNumber(expense.getExpenseNumber());
        }

        // The defective unit came back from the customer, so no shelf stock leaves for the return itself.
        String reason = "Warranty claim " + saved.getClaimNumber() + " (" + c.invoice().getInvoiceNumber() + "): " + (defect.length() > 380 ? defect.substring(0, 380) : defect);
        saved.setRmaId(rmaService.raise(c.part(), qty, reason, supplier).getId());
        saved = claimRepository.save(saved);

        auditLogService.logAction("WARRANTY_CLAIM", saved.getClaimNumber() + ": " + qty + "x " + c.part().getName() + " on " + c.invoice().getInvoiceNumber()
                + " — " + (WarrantyClaim.REFUND.equals(resolution) ? "refunded Rs." + saved.getRefundAmount() : "replaced from stock")
                + ", supplier return " + RmaService.reference(saved.getRmaId()) + " to " + supplier.getCompanyName());
        return saved;
    }

    public List<WarrantyClaim> claims() {
        return claimRepository.findTop200ByOrderByClaimIdDesc();
    }

    private int monthsFor(SparePart part) {
        return part.getWarrantyMonths() == null ? defaultMonths : part.getWarrantyMonths();
    }

    private Check verify(String invoiceNumber, String partCode) {
        String number = invoiceNumber == null ? "" : invoiceNumber.trim().toUpperCase();
        if (number.isEmpty()) throw bad("Enter the invoice number from the customer's receipt.");
        CustomerInvoice invoice = invoiceRepository.findByInvoiceNumber(number)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No invoice numbered " + number + "."));
        SparePart part = sparePartService.findByCode(partCode == null ? "" : partCode.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No part with that code."));

        // Find the part among the bill's item lines.
        int purchased = 0;
        BigDecimal unitPrice = part.getUnitPrice();
        if (invoice.getLineSummary() != null) {
            for (String line : invoice.getLineSummary().split("\n--- FINANCIAL BREAKDOWN ---")[0].split("\n")) {
                Matcher m = ITEM_LINE.matcher(line.trim());
                if (m.matches() && m.group(2).equalsIgnoreCase(part.getName())) {
                    purchased += Integer.parseInt(m.group(1));
                    unitPrice = new BigDecimal(m.group(3));
                }
            }
        }
        boolean onInvoice = purchased > 0;

        int months = monthsFor(part);
        LocalDate purchaseDate = invoice.getIssuedAt().toLocalDate();
        LocalDate expiresOn = purchaseDate.plusMonths(months);
        int claimed = claimRepository.findByInvoiceIdAndPartCode(invoice.getInvoiceId(), part.getPartCode()).stream().mapToInt(WarrantyClaim::getQuantity).sum();

        String problem = null;
        if (!onInvoice) problem = part.getName() + " isn't on " + invoice.getInvoiceNumber() + ".";
        else if (months <= 0) problem = part.getName() + " is sold without a warranty.";
        else if (!CustomerInvoice.PAID.equals(invoice.getStatus())) problem = invoice.getInvoiceNumber() + " hasn't been paid in full, so the warranty isn't active yet.";
        else if (LocalDate.now().isAfter(expiresOn)) problem = "The " + months + "-month warranty expired on " + expiresOn + ".";
        else if (claimed >= purchased) problem = "All " + purchased + " unit(s) on this invoice have already been claimed.";

        return new Check(invoice, part, onInvoice, purchased, unitPrice, months, purchaseDate, expiresOn, claimed, problem);
    }

    private static String currentUser() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
