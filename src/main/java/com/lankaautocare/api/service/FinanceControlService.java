package com.lankaautocare.api.service;

import com.lankaautocare.api.util.Money;
import com.lankaautocare.api.service.insight.AttendantAnomalyService;
import com.lankaautocare.api.entity.CustomerInvoice;
import com.lankaautocare.api.entity.DayClose;
import com.lankaautocare.api.entity.Expense;
import com.lankaautocare.api.entity.InvoicePayment;
import com.lankaautocare.api.repository.CustomerInvoiceRepository;
import com.lankaautocare.api.repository.DayCloseRepository;
import com.lankaautocare.api.repository.ExpenseRepository;
import com.lankaautocare.api.repository.InvoicePaymentRepository;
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
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

// Finance controls (proposal Function 5): the end-of-day reconciliation of
// counter takings ("Reconcile Payments") and the risk / fraud alerts shown on
// the finance dashboard. Forecourt cash is reconciled separately through the
// fuel shift handovers, so only invoice payments and expenses are covered here.
@Service
public class FinanceControlService {

    private static final int ALERT_WINDOW_DAYS = 14;
    private static final int EXPENSE_WINDOW_DAYS = 30;
    private static final int UNCLOSED_WINDOW_DAYS = 7;
    private static final List<String> COUNTER_METHODS = List.of(InvoicePayment.CASH, InvoicePayment.CARD, InvoicePayment.BANK_TRANSFER);

    @Autowired private InvoicePaymentRepository paymentRepository;
    @Autowired private CustomerInvoiceRepository invoiceRepository;
    @Autowired private ExpenseRepository expenseRepository;
    @Autowired private DayCloseRepository dayCloseRepository;
    @Autowired private ReceivablesService receivablesService;
    @Autowired private AuditLogService auditLogService;
    @Autowired private AttendantAnomalyService attendantAnomalyService;

    // A difference up to this many rupees is treated as balanced (coin rounding).
    @Value("${autocare.finance.variance-tolerance:100}")
    private double varianceTolerance;

    // A single expense at or above this is flagged for a second look.
    @Value("${autocare.finance.large-expense:50000}")
    private double largeExpense;

    // Counter payments recorded outside these hours are flagged.
    @Value("${autocare.finance.business-open-hour:6}")
    private int openHour;

    @Value("${autocare.finance.business-close-hour:22}")
    private int closeHour;

    public record CloseRequest(String date, Double countedCash, Double settledCard, Double confirmedTransfer, String note) {}

    // What the system recorded for a day, by tender.
    private record Expected(BigDecimal cashIn, BigDecimal cashExpenses, BigDecimal card, BigDecimal transfer,
                            BigDecimal online, BigDecimal points, int paymentCount) {
        BigDecimal cash() {
            return cashIn.subtract(cashExpenses);
        }
    }

    // --- Day-close reconciliation ---------------------------------------------------

    // System totals next to the counted/confirmed ones for a day.
    public Map<String, Object> reconciliation(LocalDate day) {
        Expected exp = expected(day);
        DayClose close = dayCloseRepository.findByBusinessDate(day).orElse(null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", day.toString());
        out.put("paymentCount", exp.paymentCount());
        out.put("cashReceived", exp.cashIn());
        out.put("cashExpenses", exp.cashExpenses());
        out.put("expectedCash", exp.cash());
        out.put("expectedCard", exp.card());
        out.put("expectedTransfer", exp.transfer());
        out.put("onlineSettled", exp.online());
        out.put("pointsRedeemed", exp.points());
        out.put("tolerance", varianceTolerance);
        out.put("close", close);
        // Money moved after the day was closed: the snapshot no longer matches the books.
        out.put("changedSinceClose", close != null && changedSince(close, exp));
        return out;
    }

    @Transactional
    public DayClose closeDay(CloseRequest req) {
        LocalDate day;
        try {
            day = req.date() == null || req.date().isBlank() ? LocalDate.now() : LocalDate.parse(req.date());
        } catch (DateTimeParseException e) {
            throw bad("Enter a valid date to close.");
        }
        if (day.isAfter(LocalDate.now())) throw bad("A future day can't be closed.");
        BigDecimal cash = amount(req.countedCash(), "the cash counted in the drawer");
        BigDecimal card = amount(req.settledCard(), "the card terminal settlement total");
        BigDecimal transfer = amount(req.confirmedTransfer(), "the bank transfers confirmed");

        Expected exp = expected(day);
        boolean offBalance = beyondTolerance(cash.subtract(exp.cash()))
                || beyondTolerance(card.subtract(exp.card()))
                || beyondTolerance(transfer.subtract(exp.transfer()));
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (note != null && note.length() > 300) throw bad("Keep the note under 300 characters.");
        if (offBalance && (note == null || note.length() < 10)) {
            throw bad("The day doesn't balance — explain the difference in the note (at least 10 characters) to close it.");
        }

        Optional<DayClose> existing = dayCloseRepository.findByBusinessDate(day);
        DayClose close = existing.orElseGet(DayClose::new);
        close.setBusinessDate(day);
        close.setExpectedCash(exp.cash());
        close.setCountedCash(cash);
        close.setExpectedCard(exp.card());
        close.setSettledCard(card);
        close.setExpectedTransfer(exp.transfer());
        close.setConfirmedTransfer(transfer);
        close.setNote(note);
        close.setClosedBy(currentUser());
        close.setClosedAt(LocalDateTime.now());
        DayClose saved = dayCloseRepository.save(close);

        auditLogService.logAction(existing.isPresent() ? "DAY_RECLOSED" : "DAY_CLOSED",
                day + ": cash counted Rs." + cash + " vs Rs." + exp.cash() + " expected, card Rs." + card + " vs Rs." + exp.card()
                        + ", transfers Rs." + transfer + " vs Rs." + exp.transfer() + (offBalance ? " — VARIANCE: " + note : " — balanced"));
        return saved;
    }

    // --- Risk & fraud alerts --------------------------------------------------------

    // Computed fresh from the books each time, most serious first.
    public List<Map<String, Object>> alerts() {
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> alerts = new ArrayList<>();

        // 1. Receivables: missed instalments and bills left unpaid for a long time.
        for (CustomerInvoice inv : invoiceRepository.findByStatusInOrderByIssuedAtAsc(List.of(CustomerInvoice.UNPAID, CustomerInvoice.PARTIALLY_PAID))) {
            Map<String, Object> plan = receivablesService.planView(inv);
            if (plan != null) {
                BigDecimal overdue = (BigDecimal) plan.get("overdueAmount");
                if (overdue.signum() > 0) {
                    alerts.add(alert("HIGH", "INSTALLMENT_OVERDUE", "Repayment instalment overdue",
                            inv.getInvoiceNumber() + " (" + inv.getCustomerName() + ") has missed " + plan.get("overdueCount")
                                    + " instalment(s) — Rs. " + fmt(overdue) + " overdue.", receivablesLink(inv)));
                }
                continue;
            }
            long age = ChronoUnit.DAYS.between(inv.getIssuedAt().toLocalDate(), today);
            if (age > 30) {
                alerts.add(alert(age > 60 ? "HIGH" : "MEDIUM", "INVOICE_AGED", "Invoice unpaid for " + age + " days",
                        inv.getInvoiceNumber() + " (" + inv.getCustomerName() + ") still owes Rs. " + fmt(inv.getBalanceDue())
                                + " with no repayment plan.", receivablesLink(inv)));
            }
        }

        // 2. Day-close: variances, books changed after closing, days left open.
        LocalDate windowStart = today.minusDays(ALERT_WINDOW_DAYS);
        List<InvoicePayment> recentPayments = paymentRepository.findByPaidAtBetweenOrderByPaidAtDesc(windowStart.atStartOfDay(), today.plusDays(1).atStartOfDay());
        List<Expense> recentExpenses = expenseRepository.findByExpenseDateBetweenOrderByExpenseDateDescExpenseIdDesc(today.minusDays(EXPENSE_WINDOW_DAYS), today);
        Map<LocalDate, DayClose> closes = dayCloseRepository.findByBusinessDateBetweenOrderByBusinessDateDesc(windowStart, today)
                .stream().collect(Collectors.toMap(DayClose::getBusinessDate, c -> c));

        for (DayClose close : closes.values()) {
            String date = close.getBusinessDate().toString();
            for (Object[] line : List.of(
                    new Object[]{"Cash", close.getCashVariance()},
                    new Object[]{"Card", close.getCardVariance()},
                    new Object[]{"Bank transfer", close.getTransferVariance()})) {
                BigDecimal variance = (BigDecimal) line[1];
                if (!beyondTolerance(variance)) continue;
                alerts.add(alert(variance.signum() < 0 ? "HIGH" : "MEDIUM", "DAY_VARIANCE",
                        line[0] + (variance.signum() < 0 ? " short" : " over") + " on " + date,
                        "Rs. " + fmt(variance.abs()) + (variance.signum() < 0 ? " less" : " more") + " than the system recorded. Closed by "
                                + close.getClosedBy() + (close.getNote() == null ? "." : ": \"" + close.getNote() + "\""), dayCloseLink(close.getBusinessDate())));
            }
            if (changedSince(close, expected(close.getBusinessDate(), recentPayments, recentExpenses))) {
                alerts.add(alert("HIGH", "CHANGED_AFTER_CLOSE", "Books changed after " + date + " was closed",
                        "A payment or cash expense dated " + date + " was recorded after the day close. Re-check and close the day again.", dayCloseLink(close.getBusinessDate())));
            }
        }
        for (int i = 1; i <= UNCLOSED_WINDOW_DAYS; i++) {
            LocalDate day = today.minusDays(i);
            if (closes.containsKey(day)) continue;
            Expected exp = expected(day, recentPayments, recentExpenses);
            BigDecimal counter = exp.cashIn().add(exp.card()).add(exp.transfer());
            if (counter.signum() > 0) {
                alerts.add(alert("MEDIUM", "DAY_NOT_CLOSED", day + " hasn't been reconciled",
                        "Rs. " + fmt(counter) + " was taken at the counter but the day was never closed.", dayCloseLink(day)));
            }
        }

        // 3. Counter payments keyed in outside business hours.
        for (InvoicePayment p : recentPayments) {
            int hour = p.getPaidAt().getHour();
            if (COUNTER_METHODS.contains(p.getMethod()) && (hour < openHour || hour >= closeHour)) {
                alerts.add(alert("MEDIUM", "OFF_HOURS_PAYMENT", "Payment recorded outside business hours",
                        p.getReceiptNumber() + ": Rs. " + fmt(p.getAmount()) + " by " + p.getMethod().toLowerCase().replace('_', ' ')
                                + " entered by " + p.getReceivedBy() + " at " + p.getPaidAt().toLocalDate() + " " + p.getPaidAt().toLocalTime().withNano(0) + ".",
                        "/billing?tab=today&date=" + p.getPaidAt().toLocalDate() + "&focus=" + enc(p.getReceiptNumber())));
            }
        }

        // 4. Expenses: unusually large entries and likely duplicates.
        List<Expense> live = recentExpenses.stream().filter(e -> !e.isVoided()).toList();
        for (Expense e : live) {
            if (e.getAmount().doubleValue() >= largeExpense) {
                alerts.add(alert("MEDIUM", "LARGE_EXPENSE", "Large expense " + e.getExpenseNumber(),
                        "Rs. " + fmt(e.getAmount()) + " for " + e.getDescription() + " on " + e.getExpenseDate() + ", entered by " + e.getRecordedBy() + ".", expensesLink(e.getExpenseDate(), e.getExpenseNumber())));
            }
        }
        Set<Long> reported = new HashSet<>();
        for (int i = 0; i < live.size(); i++) {
            for (int j = i + 1; j < live.size(); j++) {
                Expense a = live.get(i), b = live.get(j);
                if (reported.contains(a.getExpenseId()) || reported.contains(b.getExpenseId())) continue;
                boolean samePayee = a.getPayee() != null && a.getPayee().equalsIgnoreCase(b.getPayee());
                boolean sameText = a.getDescription().equalsIgnoreCase(b.getDescription());
                if (a.getAmount().compareTo(b.getAmount()) == 0 && a.getCategory().equals(b.getCategory()) && (samePayee || sameText)
                        && Math.abs(ChronoUnit.DAYS.between(a.getExpenseDate(), b.getExpenseDate())) <= 3) {
                    reported.add(a.getExpenseId());
                    reported.add(b.getExpenseId());
                    alerts.add(alert("HIGH", "DUPLICATE_EXPENSE", "Possible duplicate expense",
                            b.getExpenseNumber() + " and " + a.getExpenseNumber() + " are both Rs. " + fmt(a.getAmount()) + " for "
                                    + (samePayee ? a.getPayee() : a.getDescription()) + " within 3 days.",
                            expensesLink(a.getExpenseDate().isBefore(b.getExpenseDate()) ? a.getExpenseDate() : b.getExpenseDate(),
                                    b.getExpenseNumber() + "," + a.getExpenseNumber())));
                }
            }
        }

        // 6. Attendants whose voids, cash shortages or unrecorded litres stand out from the others'.
        alerts.addAll(attendantAnomalyService.alerts());

        alerts.sort(Comparator.comparingInt(a -> "HIGH".equals(a.get("severity")) ? 0 : 1));
        return alerts;
    }

    // --- helpers ----------------------------------------------------------------------

    private Expected expected(LocalDate day) {
        return expected(day,
                paymentRepository.findByPaidAtBetweenOrderByPaidAtDesc(day.atStartOfDay(), day.plusDays(1).atStartOfDay()),
                expenseRepository.findByExpenseDateBetweenOrderByExpenseDateDescExpenseIdDesc(day, day));
    }

    // Totals for one day out of lists that may span several days.
    private static Expected expected(LocalDate day, List<InvoicePayment> payments, List<Expense> expenses) {
        Map<String, BigDecimal> byMethod = new HashMap<>();
        int count = 0;
        for (InvoicePayment p : payments) {
            if (!p.getPaidAt().toLocalDate().equals(day)) continue;
            byMethod.merge(p.getMethod(), p.getAmount(), BigDecimal::add);
            count++;
        }
        BigDecimal cashOut = expenses.stream()
                .filter(e -> !e.isVoided() && e.getExpenseDate().equals(day) && "CASH".equals(e.getPaymentMethod()))
                .map(Expense::getAmount).reduce(Money.ZERO, BigDecimal::add);
        return new Expected(byMethod.getOrDefault(InvoicePayment.CASH, Money.ZERO), cashOut,
                byMethod.getOrDefault(InvoicePayment.CARD, Money.ZERO), byMethod.getOrDefault(InvoicePayment.BANK_TRANSFER, Money.ZERO),
                byMethod.getOrDefault(InvoicePayment.ONLINE, Money.ZERO), byMethod.getOrDefault(InvoicePayment.LOYALTY_POINTS, Money.ZERO), count);
    }

    private static boolean changedSince(DayClose close, Expected now) {
        return close.getExpectedCash().compareTo(now.cash()) != 0
                || close.getExpectedCard().compareTo(now.card()) != 0
                || close.getExpectedTransfer().compareTo(now.transfer()) != 0;
    }

    private boolean beyondTolerance(BigDecimal variance) {
        return variance.abs().doubleValue() > varianceTolerance;
    }

    // Each alert's Review link opens the exact item: the page, its tab and date, and
    // focus= naming the row (or rows) to scroll to and highlight.
    private static String receivablesLink(CustomerInvoice inv) {
        return "/billing?tab=receivables&focus=" + enc(inv.getInvoiceNumber());
    }

    private static String dayCloseLink(LocalDate day) {
        return "/billing?tab=today&date=" + day + "&focus=day-close";
    }

    // The expenses page lists the current month by default, so the link starts the list at the expense's date.
    private static String expensesLink(LocalDate from, String expenseNumbers) {
        return "/expenses?from=" + from + "&focus=" + enc(expenseNumbers);
    }

    private static String enc(String value) {
        return java.net.URLEncoder.encode(value == null ? "" : value, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static Map<String, Object> alert(String severity, String code, String title, String detail, String link) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("severity", severity);
        a.put("code", code);
        a.put("title", title);
        a.put("detail", detail);
        a.put("link", link);
        return a;
    }

    private static BigDecimal amount(Double value, String what) {
        if (value == null) throw bad("Enter " + what + " (0 if none).");
        if (value < 0) throw bad("Amounts can't be negative.");
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    private static String fmt(BigDecimal v) {
        return String.format("%,.2f", v);
    }

    private static String currentUser() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
