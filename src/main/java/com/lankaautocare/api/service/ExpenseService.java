package com.lankaautocare.api.service;

import com.lankaautocare.api.util.Money;
import com.lankaautocare.api.entity.Expense;
import com.lankaautocare.api.repository.ExpenseRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;

// Daily expense log (proposal Function 5 "Expense & Procurement"): running
// costs paid on the spot, by category. Entries are voided, never deleted.
@Service
public class ExpenseService {

    public static final List<String> CATEGORIES = List.of("UTILITIES", "RENT", "MAINTENANCE", "SUPPLIES", "TRANSPORT",
            "STAFF_WELFARE", "MARKETING", "BANK_CHARGES", "CUSTOMER_REFUND", "OTHER");
    private static final List<String> METHODS = List.of("CASH", "CARD", "BANK_TRANSFER");
    // How far back an expense may be entered, and the largest single entry accepted.
    private static final int MAX_BACKDATE_DAYS = 31;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("10000000");

    @Autowired private ExpenseRepository expenseRepository;
    @Autowired private AuditLogService auditLogService;

    public record ExpenseRequest(String expenseDate, String category, String description, String payee,
                                 Double amount, String paymentMethod, String reference) {}

    // Expenses in a date range with totals (voided entries are listed but not counted).
    public Map<String, Object> list(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) throw bad("The end date is before the start date.");
        List<Expense> expenses = expenseRepository.findByExpenseDateBetweenOrderByExpenseDateDescExpenseIdDesc(from, to);

        Map<String, BigDecimal> byCategory = new TreeMap<>();
        Map<String, BigDecimal> byMethod = new TreeMap<>();
        BigDecimal total = Money.ZERO;
        int counted = 0;
        for (Expense e : expenses) {
            if (e.isVoided()) continue;
            byCategory.merge(e.getCategory(), e.getAmount(), BigDecimal::add);
            byMethod.merge(e.getPaymentMethod(), e.getAmount(), BigDecimal::add);
            total = total.add(e.getAmount());
            counted++;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", from.toString());
        out.put("to", to.toString());
        out.put("count", counted);
        out.put("total", total);
        out.put("byCategory", byCategory);
        out.put("byMethod", byMethod);
        out.put("expenses", expenses);
        return out;
    }

    @Transactional
    public Expense create(ExpenseRequest req) {
        LocalDate date;
        try {
            date = req.expenseDate() == null || req.expenseDate().isBlank() ? LocalDate.now() : LocalDate.parse(req.expenseDate());
        } catch (DateTimeParseException e) {
            throw bad("Enter a valid expense date.");
        }
        LocalDate today = LocalDate.now();
        if (date.isAfter(today)) throw bad("An expense can't be dated in the future.");
        if (date.isBefore(today.minusDays(MAX_BACKDATE_DAYS))) throw bad("Expenses can be entered up to " + MAX_BACKDATE_DAYS + " days back.");

        String category = req.category() == null ? "" : req.category().trim().toUpperCase();
        if (!CATEGORIES.contains(category)) throw bad("Choose an expense category.");
        String description = req.description() == null ? "" : req.description().trim();
        if (description.length() < 3 || description.length() > 200) throw bad("Describe the expense in 3 to 200 characters.");
        BigDecimal amount = req.amount() == null ? Money.ZERO : BigDecimal.valueOf(req.amount()).setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() <= 0) throw bad("Enter the amount paid.");
        if (amount.compareTo(MAX_AMOUNT) > 0) throw bad("That amount is too large for a single expense entry.");
        String method = req.paymentMethod() == null ? "" : req.paymentMethod().trim().toUpperCase();
        if (!METHODS.contains(method)) throw bad("Payment method must be CASH, CARD or BANK_TRANSFER.");
        String reference = clean(req.reference(), 60);
        if ("BANK_TRANSFER".equals(method) && (reference == null || reference.length() < 4)) throw bad("Enter the bank transfer reference.");

        Expense e = new Expense();
        e.setExpenseDate(date);
        e.setCategory(category);
        e.setDescription(description);
        e.setPayee(clean(req.payee(), 120));
        e.setAmount(amount);
        e.setPaymentMethod(method);
        e.setReference(reference);
        e.setRecordedBy(currentUser());
        Expense saved = expenseRepository.save(e);
        saved.setExpenseNumber(String.format("EXP-%d-%05d", date.getYear(), saved.getExpenseId()));
        saved = expenseRepository.save(saved);

        auditLogService.logAction("EXPENSE_LOGGED", saved.getExpenseNumber() + ": Rs." + amount + " " + category + " — " + description
                + (saved.getPayee() == null ? "" : " (paid to " + saved.getPayee() + ")") + " by " + method);
        return saved;
    }

    @Transactional
    public Expense voidExpense(Long id, String reason) {
        Expense e = expenseRepository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Expense not found."));
        if (e.isVoided()) throw bad(e.getExpenseNumber() + " is already voided.");
        String why = reason == null ? "" : reason.trim();
        if (why.length() < 5 || why.length() > 200) throw bad("Give a reason for voiding (5 to 200 characters).");

        e.setVoided(true);
        e.setVoidReason(why);
        e.setVoidedBy(currentUser());
        e.setVoidedAt(LocalDateTime.now());
        Expense saved = expenseRepository.save(e);
        auditLogService.logAction("EXPENSE_VOIDED", e.getExpenseNumber() + " (Rs." + e.getAmount() + ") voided: " + why);
        return saved;
    }

    private static String clean(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim();
        return v.length() > max ? v.substring(0, max) : v;
    }

    private static String currentUser() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
