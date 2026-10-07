package com.lankaautocare.api.service;

import com.lankaautocare.api.util.Money;
import com.lankaautocare.api.entity.*;
import com.lankaautocare.api.repository.*;
import com.lankaautocare.api.util.PdfTheme;
import com.lankaautocare.api.util.XlsxWriter;
import com.lankaautocare.api.util.XlsxWriter.Cell;
import com.lowagie.text.pdf.PdfPTable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static com.lankaautocare.api.util.PdfTheme.*;

// Exportable finance reports (proposal Function 5: "export custom PDF/Excel
// reports"). Each report is built once as plain rows, then rendered either as
// a themed PDF or as an Excel workbook, so both always show the same figures.
@Service
public class ReportService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a");
    private static final int MAX_RANGE_DAYS = 366;

    // key -> {title, description, "RANGE" if the report takes a date range or "TODAY" if it is a snapshot}
    public static final Map<String, String[]> CATALOGUE = new LinkedHashMap<>();
    static {
        CATALOGUE.put("summary", new String[]{"Financial Summary", "Money in, money out and the net position for the period.", "RANGE"});
        CATALOGUE.put("collections", new String[]{"Collections", "Every customer payment received, with receipt numbers and methods.", "RANGE"});
        CATALOGUE.put("expenses", new String[]{"Expenses", "Day-to-day expenses logged in the period, by category.", "RANGE"});
        CATALOGUE.put("payroll", new String[]{"Payroll", "Salaries paid in the period, by employee.", "RANGE"});
        CATALOGUE.put("receivables", new String[]{"Receivables Ageing", "Unpaid customer invoices as of today, with age and repayment plans.", "TODAY"});
        CATALOGUE.put("payables", new String[]{"Supplier Payables", "Supplier bills still owed as of today, with due dates.", "TODAY"});
    }

    // A report ready to render. Cell values: String, BigDecimal (money) or Integer/Long (count).
    public record Report(String key, String title, String period, List<String[]> stats, String[] headers, float[] widths,
                         List<Object[]> rows, Object[] totals, String emptyText) {}

    @Autowired private InvoicePaymentRepository paymentRepository;
    @Autowired private CustomerInvoiceRepository invoiceRepository;
    @Autowired private ExpenseRepository expenseRepository;
    @Autowired private AccountsPayableRepository payableRepository;
    @Autowired private TechnicianSalaryRepository salaryRepository;
    @Autowired private FuelSaleRepository fuelSaleRepository;
    @Autowired private RetailTransactionRepository retailTransactionRepository;
    @Autowired private RmaRequestRepository rmaRepository;
    @Autowired private ReceivablesService receivablesService;
    @Autowired private AuditLogService auditLogService;

    public List<Map<String, String>> catalogue() {
        List<Map<String, String>> out = new ArrayList<>();
        CATALOGUE.forEach((key, info) -> {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("key", key);
            m.put("title", info[0]);
            m.put("description", info[1]);
            m.put("period", info[2]);
            out.add(m);
        });
        return out;
    }

    public Report build(String key, LocalDate from, LocalDate to) {
        if (!CATALOGUE.containsKey(key)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown report.");
        if (to.isBefore(from)) throw bad("The end date is before the start date.");
        if (ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) throw bad("Choose a period of at most one year.");
        Report report = switch (key) {
            case "summary" -> summary(from, to);
            case "collections" -> collections(from, to);
            case "expenses" -> expenses(from, to);
            case "payroll" -> payroll(from, to);
            case "receivables" -> receivables();
            default -> payables();
        };
        auditLogService.logAction("REPORT_EXPORTED", report.title() + " (" + report.period() + ")");
        return report;
    }

    // --- The reports ----------------------------------------------------------------

    // Every money movement in a period, itemised. Shared by the Financial Summary
    // and the dashboard's available-funds figure so the two can never disagree.
    //   serviceCenter / retailPos : customer payments split by what the bill was for
    //   legacyPos  : counter sales made before POS sales got receipts (30 Sep 2026),
    //                which have no payment record of their own
    //   supplierRefunds : RMA refunds Finance has settled
    public record MoneyFlow(Map<String, BigDecimal> paymentsByMethod, BigDecimal serviceCenter, BigDecimal retailPos,
                            BigDecimal legacyPos, BigDecimal fuelSales, BigDecimal supplierRefunds,
                            Map<String, BigDecimal> expensesByCategory, BigDecimal supplierPayments, BigDecimal payroll) {
        public BigDecimal moneyIn() {
            return serviceCenter.add(retailPos).add(legacyPos).add(fuelSales).add(supplierRefunds);
        }
        public BigDecimal expenses() {
            return expensesByCategory.values().stream().reduce(Money.ZERO, BigDecimal::add);
        }
        public BigDecimal moneyOut() {
            return expenses().add(supplierPayments).add(payroll);
        }
    }

    public MoneyFlow moneyFlow(LocalDate from, LocalDate to) {
        LocalDateTime start = from.atStartOfDay(), end = to.plusDays(1).atStartOfDay();

        // Money in: customer payments (loyalty points are not money), by method and by source.
        Map<String, BigDecimal> byMethod = new TreeMap<>();
        BigDecimal serviceCenter = Money.ZERO, retailPos = Money.ZERO;
        for (InvoicePayment p : paymentsIn(from, to)) {
            if (InvoicePayment.LOYALTY_POINTS.equals(p.getMethod())) continue;
            byMethod.merge(p.getMethodName(), p.getAmount(), BigDecimal::add);
            if (CustomerInvoice.SERVICE_JOB.equals(p.getInvoice().getSourceType())) serviceCenter = serviceCenter.add(p.getAmount());
            else retailPos = retailPos.add(p.getAmount());
        }
        Set<Long> invoicedSales = new HashSet<>(invoiceRepository.findSourceIdsBySourceType(CustomerInvoice.POS_SALE));
        BigDecimal legacyPos = retailTransactionRepository.findByTransactionDateBetween(start, end).stream()
                .filter(t -> !invoicedSales.contains(t.getTransactionId()))
                // The oldest sales only filled totalRevenue (netTotal came later and is 0 on them).
                .map(t -> money(t.getNetTotal() != null && t.getNetTotal() > 0 ? t.getNetTotal() : t.getTotalRevenue()))
                .reduce(Money.ZERO, BigDecimal::add);
        BigDecimal fuel = fuelSaleRepository.findBySaleDateBetween(start, end).stream()
                .filter(s -> !s.isVoided() && s.getTotalCost() != null).map(FuelSale::getTotalCost).reduce(Money.ZERO, BigDecimal::add);
        BigDecimal refunds = rmaRepository.findByFinancialStatus("SETTLED").stream()
                .filter(r -> {
                    LocalDateTime when = r.getSettledAt() != null ? r.getSettledAt() : r.getDateLogged();
                    return when != null && within(when.toLocalDate(), from, to);
                })
                .map(r -> money(r.getTotalValue())).reduce(Money.ZERO, BigDecimal::add);

        // Money out: expenses by category, supplier payments, payroll.
        Map<String, BigDecimal> byCategory = new TreeMap<>();
        for (Expense e : expensesIn(from, to)) byCategory.merge(e.getCategory(), e.getAmount(), BigDecimal::add);
        BigDecimal supplierPayments = Money.ZERO;
        for (AccountsPayable ap : payableRepository.findAll()) {
            for (PaymentRecord pr : ap.getPaymentHistory()) {
                if (pr.getPaymentDate() != null && pr.getAmountPaid() != null && within(pr.getPaymentDate().toLocalDate(), from, to)) {
                    supplierPayments = supplierPayments.add(money(pr.getAmountPaid()));
                }
            }
        }
        BigDecimal payroll = salariesIn(from, to).stream().map(s -> money(s.getTotalSalary())).reduce(Money.ZERO, BigDecimal::add);
        return new MoneyFlow(byMethod, serviceCenter, retailPos, legacyPos, fuel, refunds, byCategory, supplierPayments, payroll);
    }

    private Report summary(LocalDate from, LocalDate to) {
        MoneyFlow flow = moneyFlow(from, to);
        List<Object[]> rows = new ArrayList<>();
        flow.paymentsByMethod().forEach((method, amount) -> rows.add(new Object[]{"Money in", "Workshop & counter — " + method, amount}));
        if (flow.legacyPos().signum() > 0) rows.add(new Object[]{"Money in", "Counter sales before receipts", flow.legacyPos()});
        rows.add(new Object[]{"Money in", "Fuel station sales", flow.fuelSales()});
        if (flow.supplierRefunds().signum() > 0) rows.add(new Object[]{"Money in", "Supplier refunds (returns)", flow.supplierRefunds()});
        rows.add(new Object[]{"", "Total money in", flow.moneyIn()});

        flow.expensesByCategory().forEach((category, amount) -> rows.add(new Object[]{"Money out", "Expenses — " + label(category), amount}));
        rows.add(new Object[]{"Money out", "Payments to suppliers", flow.supplierPayments()});
        rows.add(new Object[]{"Money out", "Payroll", flow.payroll()});
        rows.add(new Object[]{"", "Total money out", flow.moneyOut()});

        BigDecimal net = flow.moneyIn().subtract(flow.moneyOut());
        BigDecimal receivable = openInvoices().stream().map(CustomerInvoice::getBalanceDue).reduce(Money.ZERO, BigDecimal::add);
        return new Report("summary", "Financial Summary", period(from, to),
                List.of(stat("Money in", flow.moneyIn()), stat("Money out", flow.moneyOut()), stat("Net position", net), stat("Owed by customers today", receivable)),
                new String[]{"Section", "Item", "Amount (Rs.)"}, new float[]{1.6f, 5f, 2f},
                rows, new Object[]{"", "Net position for the period", net}, "No financial activity in this period.");
    }

    private Report collections(LocalDate from, LocalDate to) {
        List<InvoicePayment> payments = paymentsIn(from, to);
        payments.sort(Comparator.comparing(InvoicePayment::getPaidAt));
        List<Object[]> rows = new ArrayList<>();
        BigDecimal total = Money.ZERO, cash = Money.ZERO, points = Money.ZERO;
        for (InvoicePayment p : payments) {
            CustomerInvoice inv = p.getInvoice();
            rows.add(new Object[]{p.getReceiptNumber(), p.getPaidAt().format(WHEN), inv.getInvoiceNumber(), nz(inv.getCustomerName()),
                    p.getMethodName(), p.getReceivedBy(), p.getAmount()});
            if (InvoicePayment.LOYALTY_POINTS.equals(p.getMethod())) {
                points = points.add(p.getAmount());
            } else {
                total = total.add(p.getAmount());
                if (InvoicePayment.CASH.equals(p.getMethod())) cash = cash.add(p.getAmount());
            }
        }
        return new Report("collections", "Collections", period(from, to),
                List.of(stat("Money collected", total), stat("Of which cash", cash), stat("Paid with points", points), stat("Payments", payments.size())),
                new String[]{"Receipt", "Date", "Invoice", "Customer", "Method", "Received by", "Amount (Rs.)"},
                new float[]{1.7f, 2.2f, 1.7f, 2.4f, 1.6f, 1.9f, 1.6f},
                rows, new Object[]{"Total (money and points)", "", "", "", "", "", total.add(points)}, "No payments were received in this period.");
    }

    private Report expenses(LocalDate from, LocalDate to) {
        List<Expense> expenses = expensesIn(from, to);
        expenses.sort(Comparator.comparing(Expense::getExpenseDate).thenComparing(Expense::getExpenseId));
        List<Object[]> rows = new ArrayList<>();
        BigDecimal total = Money.ZERO, cash = Money.ZERO;
        Map<String, BigDecimal> byCategory = new HashMap<>();
        for (Expense e : expenses) {
            rows.add(new Object[]{e.getExpenseNumber(), e.getExpenseDate().format(DAY), label(e.getCategory()), e.getDescription(),
                    nz(e.getPayee()), label(e.getPaymentMethod()), e.getRecordedBy(), e.getAmount()});
            total = total.add(e.getAmount());
            if ("CASH".equals(e.getPaymentMethod())) cash = cash.add(e.getAmount());
            byCategory.merge(e.getCategory(), e.getAmount(), BigDecimal::add);
        }
        String biggest = byCategory.entrySet().stream().max(Map.Entry.comparingByValue()).map(e -> label(e.getKey())).orElse("—");
        return new Report("expenses", "Expenses", period(from, to),
                List.of(stat("Total spent", total), stat("Paid in cash", cash), stat("Biggest category", biggest), stat("Entries", expenses.size())),
                new String[]{"Number", "Date", "Category", "Description", "Paid to", "Method", "Recorded by", "Amount (Rs.)"},
                new float[]{1.7f, 1.5f, 1.8f, 3.2f, 2f, 1.4f, 1.7f, 1.6f},
                rows, new Object[]{"Total", "", "", "", "", "", "", total}, "No expenses were logged in this period.");
    }

    private Report payroll(LocalDate from, LocalDate to) {
        List<TechnicianSalary> salaries = salariesIn(from, to);
        salaries.sort(Comparator.comparing(TechnicianSalary::getPaymentDate).thenComparing(TechnicianSalary::getTechnicianName));
        List<Object[]> rows = new ArrayList<>();
        BigDecimal total = Money.ZERO, hours = Money.ZERO;
        for (TechnicianSalary s : salaries) {
            rows.add(new Object[]{s.getTechnicianName(), s.getMonth(), s.getPaymentDate().format(DAY),
                    money(s.getHoursWorked()), money(s.getHourlyRate()), money(s.getTotalSalary())});
            total = total.add(money(s.getTotalSalary()));
            hours = hours.add(money(s.getHoursWorked()));
        }
        return new Report("payroll", "Payroll", period(from, to),
                List.of(stat("Total paid", total), stat("Pay slips", salaries.size()), stat("Hours paid", String.format("%,.2f", hours))),
                new String[]{"Employee", "Pay period", "Paid on", "Hours", "Rate per hour (Rs.)", "Total (Rs.)"},
                new float[]{2.6f, 2f, 1.7f, 1.3f, 1.8f, 1.8f},
                rows, new Object[]{"Total", "", "", hours, "", total}, "No salaries were paid in this period.");
    }

    private Report receivables() {
        LocalDate today = LocalDate.now();
        List<Object[]> rows = new ArrayList<>();
        BigDecimal total = Money.ZERO, paid = Money.ZERO, balance = Money.ZERO, overdue = Money.ZERO, over30 = Money.ZERO;
        for (CustomerInvoice inv : openInvoices()) {
            int age = (int) ChronoUnit.DAYS.between(inv.getIssuedAt().toLocalDate(), today);
            Map<String, Object> plan = receivablesService.planView(inv);
            String planText = "Due in full";
            if (plan != null) {
                BigDecimal late = (BigDecimal) plan.get("overdueAmount");
                overdue = overdue.add(late);
                planText = plan.get("installmentsPaid") + "/" + plan.get("installments") + " " + String.valueOf(plan.get("frequency")).toLowerCase()
                        + (late.signum() > 0 ? " — overdue" : "");
            }
            rows.add(new Object[]{inv.getInvoiceNumber(), inv.getIssuedAt().format(DAY), nz(inv.getCustomerName()), nz(inv.getVehicleRegNo()),
                    age, planText, inv.getTotalAmount(), inv.getAmountPaid(), inv.getBalanceDue()});
            total = total.add(inv.getTotalAmount());
            paid = paid.add(inv.getAmountPaid());
            balance = balance.add(inv.getBalanceDue());
            if (age > 30) over30 = over30.add(inv.getBalanceDue());
        }
        return new Report("receivables", "Receivables Ageing", "As of " + today.format(DAY),
                List.of(stat("Owed by customers", balance), stat("Older than 30 days", over30), stat("Overdue instalments", overdue), stat("Open invoices", rows.size())),
                new String[]{"Invoice", "Issued", "Customer", "Vehicle", "Age (days)", "Repayment plan", "Total (Rs.)", "Paid (Rs.)", "Balance (Rs.)"},
                new float[]{1.7f, 1.5f, 2.4f, 1.4f, 1.1f, 2.2f, 1.5f, 1.5f, 1.5f},
                rows, new Object[]{"Total", "", "", "", "", "", total, paid, balance}, "Nothing is owed — every customer invoice is paid.");
    }

    private Report payables() {
        LocalDate today = LocalDate.now();
        List<AccountsPayable> open = new ArrayList<>(payableRepository.findByStatusNot("PAID"));
        open.sort(Comparator.comparing(AccountsPayable::getDueDate));
        List<Object[]> rows = new ArrayList<>();
        BigDecimal total = Money.ZERO, paid = Money.ZERO, balance = Money.ZERO, overdue = Money.ZERO;
        for (AccountsPayable ap : open) {
            BigDecimal amount = money(ap.getTotalInvoiceAmount()), settled = money(ap.getAmountPaid()), owing = amount.subtract(settled);
            boolean late = ap.getDueDate().isBefore(today);
            rows.add(new Object[]{nz(ap.getSupplierName()), label(nz(ap.getSupplyCategory())), ap.getDueDate().format(DAY),
                    late ? "Overdue" : label(ap.getStatus()), amount, settled, owing});
            total = total.add(amount);
            paid = paid.add(settled);
            balance = balance.add(owing);
            if (late) overdue = overdue.add(owing);
        }
        return new Report("payables", "Supplier Payables", "As of " + today.format(DAY),
                List.of(stat("Owed to suppliers", balance), stat("Overdue", overdue), stat("Open bills", rows.size())),
                new String[]{"Supplier", "Category", "Due", "Status", "Bill amount (Rs.)", "Paid (Rs.)", "Balance (Rs.)"},
                new float[]{3f, 1.8f, 1.6f, 1.4f, 1.8f, 1.6f, 1.8f},
                rows, new Object[]{"Total", "", "", "", total, paid, balance}, "No supplier bills are outstanding.");
    }

    // --- Rendering ------------------------------------------------------------------

    public byte[] toPdf(Report r) {
        return PdfTheme.render(true, r.title(), r.period(), doc -> {
            doc.add(stats(r.stats().toArray(String[][]::new)));
            doc.add(section(r.title()));
            if (r.rows().isEmpty()) {
                doc.add(note(r.emptyText()));
                return;
            }
            int[] aligns = aligns(r);
            PdfPTable table = table(r.widths(), r.headers(), aligns);
            for (int i = 0; i < r.rows().size(); i++) row(table, i, aligns, text(r.rows().get(i)));
            totalRow(table, aligns, text(r.totals()));
            doc.add(table);
        });
    }

    public byte[] toXlsx(Report r) {
        List<List<Cell>> rows = new ArrayList<>();
        rows.add(List.of(XlsxWriter.cell(PdfTheme.COMPANY + " — " + r.title(), XlsxWriter.TITLE)));
        rows.add(List.of(XlsxWriter.cell(r.period() + " · generated " + LocalDateTime.now().format(WHEN), XlsxWriter.MUTED)));
        rows.add(List.of());
        for (String[] s : r.stats()) rows.add(List.of(XlsxWriter.cell(s[0], XlsxWriter.BOLD), XlsxWriter.cell(s[1], XlsxWriter.PLAIN)));
        rows.add(List.of());
        rows.add(Arrays.stream(r.headers()).map(h -> XlsxWriter.cell(h, XlsxWriter.HEADER)).toList());
        int headerRow = rows.size();
        for (Object[] row : r.rows()) rows.add(cells(row, false));
        if (!r.rows().isEmpty()) rows.add(cells(r.totals(), true));
        else rows.add(List.of(XlsxWriter.cell(r.emptyText(), XlsxWriter.MUTED)));

        double[] widths = new double[r.widths().length];
        for (int i = 0; i < widths.length; i++) widths[i] = Math.max(12, r.widths()[i] * 9);
        return XlsxWriter.write(r.title(), widths, rows, headerRow);
    }

    private static List<Cell> cells(Object[] row, boolean bold) {
        List<Cell> cells = new ArrayList<>();
        for (Object v : row) {
            if (v == null || "".equals(v)) cells.add(null);
            else if (v instanceof BigDecimal) cells.add(XlsxWriter.cell(v, bold ? XlsxWriter.BOLD_MONEY : XlsxWriter.MONEY));
            else cells.add(XlsxWriter.cell(v, bold ? XlsxWriter.BOLD : XlsxWriter.PLAIN));
        }
        return cells;
    }

    // Numbers are right-aligned; the column type is taken from the totals row, then the first data row.
    private static int[] aligns(Report r) {
        int[] aligns = new int[r.headers().length];
        for (int i = 0; i < aligns.length; i++) {
            Object sample = r.rows().isEmpty() ? null : r.rows().get(0)[i];
            aligns[i] = sample instanceof Number || r.totals()[i] instanceof Number ? RIGHT : LEFT;
        }
        return aligns;
    }

    private static String[] text(Object[] row) {
        String[] out = new String[row.length];
        for (int i = 0; i < row.length; i++) {
            Object v = row[i];
            out[i] = v == null ? "" : v instanceof BigDecimal bd ? String.format("%,.2f", bd) : String.valueOf(v);
        }
        return out;
    }

    // --- helpers ----------------------------------------------------------------------

    private List<InvoicePayment> paymentsIn(LocalDate from, LocalDate to) {
        return new ArrayList<>(paymentRepository.findByPaidAtBetweenOrderByPaidAtDesc(from.atStartOfDay(), to.plusDays(1).atStartOfDay()));
    }

    private List<Expense> expensesIn(LocalDate from, LocalDate to) {
        return new ArrayList<>(expenseRepository.findByExpenseDateBetweenOrderByExpenseDateDescExpenseIdDesc(from, to).stream().filter(e -> !e.isVoided()).toList());
    }

    private List<TechnicianSalary> salariesIn(LocalDate from, LocalDate to) {
        return new ArrayList<>(salaryRepository.findAll().stream().filter(s -> s.getPaymentDate() != null && within(s.getPaymentDate(), from, to)).toList());
    }

    private List<CustomerInvoice> openInvoices() {
        return invoiceRepository.findByStatusInOrderByIssuedAtAsc(List.of(CustomerInvoice.UNPAID, CustomerInvoice.PARTIALLY_PAID));
    }

    private static boolean within(LocalDate day, LocalDate from, LocalDate to) {
        return !day.isBefore(from) && !day.isAfter(to);
    }

    private static String period(LocalDate from, LocalDate to) {
        return from.equals(to) ? from.format(DAY) : from.format(DAY) + " – " + to.format(DAY);
    }

    private static String[] stat(String label, Object value) {
        return new String[]{label, value instanceof BigDecimal bd ? PdfTheme.money(bd) : String.valueOf(value)};
    }

    // BANK_TRANSFER -> "Bank transfer"
    private static String label(String code) {
        if (code == null || code.isBlank()) return "—";
        String s = code.replace('_', ' ').toLowerCase();
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static BigDecimal money(Double v) {
        return BigDecimal.valueOf(v == null ? 0.0 : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
