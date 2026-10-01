package com.lankaautocare.api.service;

import com.lankaautocare.api.util.Money;
import com.lankaautocare.api.entity.CustomerInvoice;
import com.lankaautocare.api.entity.RepaymentPlan;
import com.lankaautocare.api.repository.CustomerInvoiceRepository;
import com.lankaautocare.api.repository.RepaymentPlanRepository;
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
import java.time.temporal.ChronoUnit;
import java.util.*;

// Accounts receivable (proposal Function 5): unpaid customer invoices by age,
// and repayment plans for customers paying a bill in instalments. Payments
// themselves are still recorded through InvoiceService.
@Service
public class ReceivablesService {

    private static final List<String> FREQUENCIES = List.of(RepaymentPlan.WEEKLY, RepaymentPlan.FORTNIGHTLY, RepaymentPlan.MONTHLY);
    private static final int MAX_INSTALLMENTS = 24;
    private static final int MAX_FIRST_DUE_DAYS = 60;
    // Ageing buckets: label and the oldest age (in days) each one holds.
    private static final String[] BUCKET_LABELS = {"0–7 days", "8–30 days", "31–60 days", "Over 60 days"};
    private static final int[] BUCKET_LIMITS = {7, 30, 60, Integer.MAX_VALUE};

    @Autowired private CustomerInvoiceRepository invoiceRepository;
    @Autowired private RepaymentPlanRepository planRepository;
    @Autowired private AuditLogService auditLogService;

    public record PlanRequest(Integer installments, String frequency, String firstDueDate, String note) {}

    // Every unpaid invoice with its age and plan state, plus ageing totals.
    public Map<String, Object> receivables() {
        LocalDate today = LocalDate.now();
        List<CustomerInvoice> open = invoiceRepository.findByStatusInOrderByIssuedAtAsc(List.of(CustomerInvoice.UNPAID, CustomerInvoice.PARTIALLY_PAID));

        BigDecimal[] bucketAmount = new BigDecimal[BUCKET_LABELS.length];
        int[] bucketCount = new int[BUCKET_LABELS.length];
        Arrays.fill(bucketAmount, Money.ZERO);
        BigDecimal total = Money.ZERO, overdueInstallments = Money.ZERO, onPlan = Money.ZERO;
        int overduePlans = 0, plans = 0;

        List<Map<String, Object>> rows = new ArrayList<>();
        for (CustomerInvoice inv : open) {
            int age = (int) ChronoUnit.DAYS.between(inv.getIssuedAt().toLocalDate(), today);
            int bucket = bucketOf(age);
            bucketAmount[bucket] = bucketAmount[bucket].add(inv.getBalanceDue());
            bucketCount[bucket]++;
            total = total.add(inv.getBalanceDue());

            Map<String, Object> plan = planView(inv);
            if (plan != null) {
                plans++;
                onPlan = onPlan.add(inv.getBalanceDue());
                BigDecimal overdue = (BigDecimal) plan.get("overdueAmount");
                if (overdue.signum() > 0) {
                    overduePlans++;
                    overdueInstallments = overdueInstallments.add(overdue);
                }
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("invoice", inv);
            row.put("ageDays", age);
            row.put("bucket", BUCKET_LABELS[bucket]);
            row.put("plan", plan);
            rows.add(row);
        }

        List<Map<String, Object>> buckets = new ArrayList<>();
        for (int i = 0; i < BUCKET_LABELS.length; i++) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("label", BUCKET_LABELS[i]);
            b.put("count", bucketCount[i]);
            b.put("amount", bucketAmount[i]);
            buckets.add(b);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asOf", today.toString());
        out.put("invoiceCount", open.size());
        out.put("totalOutstanding", total);
        out.put("buckets", buckets);
        out.put("planCount", plans);
        out.put("onPlanAmount", onPlan);
        out.put("overduePlanCount", overduePlans);
        out.put("overdueInstallmentAmount", overdueInstallments);
        out.put("rows", rows);
        return out;
    }

    // Agree (or change) the instalment schedule for the balance still due.
    @Transactional
    public Map<String, Object> setPlan(Long invoiceId, PlanRequest req) {
        CustomerInvoice inv = find(invoiceId);
        if (CustomerInvoice.PAID.equals(inv.getStatus())) throw bad(inv.getInvoiceNumber() + " is already paid.");

        int n = req.installments() == null ? 0 : req.installments();
        if (n < 2 || n > MAX_INSTALLMENTS) throw bad("A plan needs between 2 and " + MAX_INSTALLMENTS + " instalments.");
        String frequency = req.frequency() == null ? "" : req.frequency().trim().toUpperCase();
        if (!FREQUENCIES.contains(frequency)) throw bad("Frequency must be WEEKLY, FORTNIGHTLY or MONTHLY.");
        LocalDate firstDue;
        try {
            firstDue = LocalDate.parse(req.firstDueDate() == null ? "" : req.firstDueDate());
        } catch (DateTimeParseException e) {
            throw bad("Enter the date the first instalment is due.");
        }
        LocalDate today = LocalDate.now();
        if (firstDue.isBefore(today)) throw bad("The first instalment can't be due in the past.");
        if (firstDue.isAfter(today.plusDays(MAX_FIRST_DUE_DAYS))) throw bad("The first instalment must be due within " + MAX_FIRST_DUE_DAYS + " days.");
        if (inv.getBalanceDue().compareTo(BigDecimal.valueOf(n)) < 0) throw bad("The balance is too small to split into " + n + " instalments.");
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (note != null && note.length() > 200) throw bad("Keep the note under 200 characters.");

        Optional<RepaymentPlan> existing = planRepository.findByInvoiceInvoiceId(invoiceId);
        RepaymentPlan plan = existing.orElseGet(RepaymentPlan::new);
        plan.setInvoice(inv);
        plan.setInstallments(n);
        plan.setFrequency(frequency);
        plan.setFirstDueDate(firstDue);
        // A changed plan re-spreads whatever is still owed today.
        plan.setPlannedAmount(inv.getBalanceDue());
        plan.setPaidBeforePlan(inv.getAmountPaid());
        plan.setNote(note);
        plan.setCreatedBy(currentUser());
        plan.setCreatedAt(LocalDateTime.now());
        planRepository.save(plan);

        auditLogService.logAction(existing.isPresent() ? "REPAYMENT_PLAN_CHANGED" : "REPAYMENT_PLAN_SET",
                inv.getInvoiceNumber() + " (" + inv.getCustomerName() + "): Rs." + inv.getBalanceDue() + " over " + n + " "
                        + frequency.toLowerCase() + " instalments from " + firstDue);
        return planView(inv);
    }

    @Transactional
    public void removePlan(Long invoiceId) {
        CustomerInvoice inv = find(invoiceId);
        RepaymentPlan plan = planRepository.findByInvoiceInvoiceId(invoiceId)
                .orElseThrow(() -> bad(inv.getInvoiceNumber() + " has no repayment plan."));
        planRepository.delete(plan);
        auditLogService.logAction("REPAYMENT_PLAN_REMOVED", inv.getInvoiceNumber() + " (" + inv.getCustomerName() + ") — balance Rs." + inv.getBalanceDue() + " is due in full again");
    }

    // The schedule with each instalment's state, or null when the invoice has no plan.
    // Money paid since the plan was agreed fills the instalments oldest first.
    public Map<String, Object> planView(CustomerInvoice inv) {
        RepaymentPlan plan = planRepository.findByInvoiceInvoiceId(inv.getInvoiceId()).orElse(null);
        if (plan == null) return null;

        LocalDate today = LocalDate.now();
        int n = plan.getInstallments();
        BigDecimal each = plan.getPlannedAmount().divide(BigDecimal.valueOf(n), 2, RoundingMode.DOWN);
        BigDecimal last = plan.getPlannedAmount().subtract(each.multiply(BigDecimal.valueOf(n - 1L)));
        BigDecimal paidSince = inv.getAmountPaid().subtract(plan.getPaidBeforePlan()).max(Money.ZERO).min(plan.getPlannedAmount());

        List<Map<String, Object>> schedule = new ArrayList<>();
        BigDecimal remaining = paidSince, overdue = Money.ZERO, nextAmount = null;
        LocalDate nextDue = null;
        int paidCount = 0, overdueCount = 0;
        for (int i = 0; i < n; i++) {
            LocalDate due = dueDate(plan, i);
            BigDecimal amount = i == n - 1 ? last : each;
            BigDecimal paid = remaining.min(amount);
            remaining = remaining.subtract(paid);
            BigDecimal owing = amount.subtract(paid);

            String status;
            if (owing.signum() == 0) {
                status = "PAID";
                paidCount++;
            } else if (due.isBefore(today)) {
                status = "OVERDUE";
                overdue = overdue.add(owing);
                overdueCount++;
            } else {
                status = nextDue == null ? "DUE" : "UPCOMING";
            }
            if (owing.signum() > 0 && nextDue == null) {
                nextDue = due;
                nextAmount = owing;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("number", i + 1);
            row.put("dueDate", due.toString());
            row.put("amount", amount);
            row.put("paid", paid);
            row.put("status", status);
            schedule.add(row);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("planId", plan.getPlanId());
        out.put("installments", n);
        out.put("frequency", plan.getFrequency());
        out.put("firstDueDate", plan.getFirstDueDate().toString());
        out.put("plannedAmount", plan.getPlannedAmount());
        out.put("installmentAmount", each);
        out.put("paidTowardsPlan", paidSince);
        out.put("installmentsPaid", paidCount);
        out.put("nextDueDate", nextDue == null ? null : nextDue.toString());
        out.put("nextDueAmount", nextAmount);
        out.put("overdueCount", overdueCount);
        out.put("overdueAmount", overdue);
        // What the customer should pay now: everything overdue, or else the next instalment.
        out.put("amountDueNow", overdue.signum() > 0 ? overdue : (nextAmount == null ? Money.ZERO : nextAmount));
        out.put("note", plan.getNote());
        out.put("createdBy", plan.getCreatedBy());
        out.put("createdAt", plan.getCreatedAt());
        out.put("schedule", schedule);
        return out;
    }

    public boolean hasPlan(Long invoiceId) {
        return planRepository.findByInvoiceInvoiceId(invoiceId).isPresent();
    }

    private static LocalDate dueDate(RepaymentPlan plan, int index) {
        LocalDate first = plan.getFirstDueDate();
        return switch (plan.getFrequency()) {
            case RepaymentPlan.WEEKLY -> first.plusWeeks(index);
            case RepaymentPlan.FORTNIGHTLY -> first.plusWeeks(2L * index);
            default -> first.plusMonths(index);
        };
    }

    private static int bucketOf(int age) {
        for (int i = 0; i < BUCKET_LIMITS.length; i++) {
            if (age <= BUCKET_LIMITS[i]) return i;
        }
        return BUCKET_LIMITS.length - 1;
    }

    private CustomerInvoice find(Long id) {
        return invoiceRepository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found."));
    }

    private static String currentUser() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
